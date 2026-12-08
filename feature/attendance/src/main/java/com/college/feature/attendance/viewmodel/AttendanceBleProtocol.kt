package com.college.feature.attendance.viewmodel

import androidx.compose.runtime.Immutable
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Locale
import java.util.TimeZone

// Fixed-size RSSI sample ring — no per-sample List allocation/growth.
// Kept immutable-at-API (copy-on-write of the small ring array) so existing
// call sites and the @Immutable contract stay valid; bounded to maxSamples.
@Immutable
data class PeerData(
    val peerId: String,
    val rssiSamples: IntArray = IntArray(0),
    val sampleCount: Int = 0,
    val medianRssi: Int = -99
) {
    companion object {
        private val medianSortScratch = ThreadLocal.withInitial { IntArray(16) }
    }

    val count: Int get() = sampleCount

    fun withSample(rssi: Int, maxSamples: Int = 10): PeerData {
        val newCount = if (sampleCount < maxSamples) sampleCount + 1 else maxSamples
        val buf = IntArray(newCount)
        if (sampleCount < maxSamples) {
            if (sampleCount > 0) rssiSamples.copyInto(buf, 0, 0, sampleCount)
            buf[sampleCount] = rssi
        } else {
            // drop oldest (index 0), shift left, append newest
            rssiSamples.copyInto(buf, 0, 1, sampleCount)
            buf[newCount - 1] = rssi
        }
        var scratch = medianSortScratch.get()!!
        if (scratch.size < newCount) {
            scratch = IntArray(newCount)
            medianSortScratch.set(scratch)
        }
        buf.copyInto(scratch, 0, 0, newCount)
        Arrays.sort(scratch, 0, newCount)
        val median = scratch[newCount / 2]
        return PeerData(
            peerId = peerId,
            rssiSamples = buf,
            sampleCount = newCount,
            medianRssi = median
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PeerData) return false
        return peerId == other.peerId && sampleCount == other.sampleCount &&
            medianRssi == other.medianRssi && rssiSamples.contentEquals(other.rssiSamples)
    }

    override fun hashCode(): Int {
        var result = peerId.hashCode()
        result = 31 * result + rssiSamples.contentHashCode()
        result = 31 * result + sampleCount
        result = 31 * result + medianRssi
        return result
    }
}

data class TeacherBeacon(
    val token: String,
    val salt: String,
    val semester: Int?
)

/**
 * Pure Kotlin BLE packet parsing, identity key derivation, and ISO-8601 epoch parsing.
 * Isolated from AndroidViewModel so wire contracts can be exhaustively unit tested on JVM.
 */
object AttendanceBleProtocol {
    // Valid neighbor short id: 6 chars of A–Z / 0–9 / '-' (hex device keys).
    val PEER_ID_PATTERN = Regex("[0-9A-Z-]{6}")

    private val ISO_MILLI_TRIM = Regex("\\.(\\d{3})\\d*")
    private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")
    private val ISO_PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss"
    )
    private val ISO_PARSERS = object : ThreadLocal<List<SimpleDateFormat>>() {
        override fun initialValue(): List<SimpleDateFormat> = ISO_PATTERNS.map { pat ->
            SimpleDateFormat(pat, Locale.US).apply {
                isLenient = false
                timeZone = UTC_TZ
            }
        }
    }

    // Deterministic 6-hex short key matching backend identity derivation (16.7M space).
    fun deriveShortDeviceId(canonical: String, fallback: String = "000000"): String {
        val src = canonical.trim().uppercase().ifEmpty { fallback }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(src.toByteArray(Charsets.UTF_8))
        return digest.take(3).joinToString("") { "%02X".format(it) }
    }

    // H5 beacon: "/"+token(4)+wireSalt(4)+[semester(1)]
    fun buildTeacherBeacon(sessionId: String, sessionSalt: String, semester: Int?): String =
        if (semester != null) "/$sessionId$sessionSalt$semester" else "/$sessionId$sessionSalt"

    // Parses H5 ("/"+token(4)+salt(4)+[semester]) or legacy ("S:..." / "SESSION:...") beacons.
    fun parseTeacherBeacon(rawMsg: String): TeacherBeacon? {
        val cleanMsg = rawMsg.trim()
        if (cleanMsg.startsWith("/")) {
            if (cleanMsg.length < 9) return null
            val token = cleanMsg.substring(1, 5)
            val salt = cleanMsg.substring(5, 9)
            if (!token.all { it.isLetterOrDigit() } || !salt.all { it.isLetterOrDigit() }) {
                return null
            }
            val sem = if (cleanMsg.length >= 10) cleanMsg.substring(9, 10).toIntOrNull() else null
            return TeacherBeacon(token.uppercase(), salt.uppercase(), sem)
        }
        if (cleanMsg.startsWith("S:") || cleanMsg.startsWith("SESSION:")) {
            val parts = cleanMsg.split(":")
            if (parts.size < 2) return null
            val token = parts[1].trim()
            if (token.isEmpty()) return null
            val salt = if (parts.size >= 3) parts[2].trim() else ""
            val sem = parts.getOrNull(3)?.trim()?.toIntOrNull()
            return TeacherBeacon(token.uppercase(), salt.uppercase(), sem)
        }
        return null
    }

    // Extracts target identifier from compact ("\<id>") or legacy ("V:<id>:OK") verdict frames.
    fun parseVerdictTarget(rawMsg: String): String? {
        val cleanMsg = rawMsg.trim()
        if (cleanMsg.startsWith("\\")) {
            return cleanMsg.substring(1).trim().takeIf { it.isNotEmpty() }
        }
        if (cleanMsg.startsWith("V:")) {
            val parts = cleanMsg.split(":")
            if (parts.size >= 3 && parts[2] == "OK") {
                return parts[1].trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    fun matchesVerdictTarget(
        targetId: String,
        studentShortId: String,
        currentRollNumber: String
    ): Boolean {
        if (targetId.isBlank()) return false
        return targetId.equals(studentShortId, ignoreCase = true) ||
            targetId.equals(currentRollNumber, ignoreCase = true) ||
            (currentRollNumber.isNotBlank() && currentRollNumber.endsWith(targetId, ignoreCase = true))
    }

    // Exact peer discovery wire contract: "<latched session token (4 chars)><peer short id (6 chars)>".
    fun parsePeerProbe(rawMsg: String, detectedSessionId: String, ownShortId: String): String? {
        if (detectedSessionId == "----" || detectedSessionId.isEmpty()) return null
        val cleanMsg = rawMsg.trim()
        val sessionLen = detectedSessionId.length
        val isPeerProbe = cleanMsg.length == sessionLen + 6 &&
            cleanMsg.startsWith(detectedSessionId) &&
            !cleanMsg.startsWith("S:") && !cleanMsg.startsWith("SESSION:") &&
            !cleanMsg.startsWith("/") && !cleanMsg.startsWith("\\")
        if (!isPeerProbe) return null
        val peerId = cleanMsg.substring(sessionLen).uppercase()
        if (peerId == ownShortId || !PEER_ID_PATTERN.matches(peerId)) return null
        return peerId
    }

    // Filters discovered peers by RSSI floor and scan persistence (>= 2 packets once >2 peers
    // are visible, preventing single-packet hallway reflections from polluting neighbor ranks)
    // and ranks strongest/most-persistent peers first.
    fun filterAndRankPeers(
        peers: Collection<PeerData>,
        rssiCutoff: Int,
        requireMultiPacket: Boolean = peers.size > 2,
        limit: Int = 64
    ): List<String> {
        val minSamples = if (requireMultiPacket) 2 else 1
        return peers.asSequence()
            .filter { it.sampleCount >= minSamples && it.medianRssi >= rssiCutoff }
            .sortedWith(
                compareByDescending<PeerData> { it.medianRssi }
                    .thenByDescending { it.sampleCount }
                    .thenBy { it.peerId }
            )
            .take(limit)
            .map { it.peerId }
            .toList()
    }

    // Parses ISO-8601 server timestamps safely on minSdk 24+ and JVM without requiring java.time desugaring.
    fun parseIsoToEpochMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val normalized = iso.trim()
            .replace("Z", "+00:00")
            .replace(ISO_MILLI_TRIM) { m -> ".${m.groupValues[1]}" }
        val parsers = ISO_PARSERS.get().orEmpty()
        for (parser in parsers) {
            try {
                val parsed = parser.parse(normalized)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // try next ISO pattern
            }
        }
        return null
    }
}
