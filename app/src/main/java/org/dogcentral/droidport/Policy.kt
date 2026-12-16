package org.dogcentral.droidport

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

// QR codes and the Copy Link action must contain the connection URL only.
fun isShareLink(url: String): Boolean = runCatching {
    val uri = java.net.URI(url)
    uri.scheme == "https" && uri.host != null && uri.port == 8443 &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.rawPath.isEmpty() || uri.rawPath == "/")
}.getOrDefault(false)

fun tailAddress(ip: String): Boolean {
    val parts = ip.split('.')
    return parts.size == 4 && parts[0] == "100" && parts[1].toIntOrNull() in 64..127 &&
        parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString() == it }
}

// The Go bridge connects a UDP socket to the validated local WebRTC socket.
// Its exact source IP and port are supplied over the private control pipe.
// A local peer-reflexive address is what the browser sees beyond the relay,
// not the local socket address. It must never be used to identify the peer.
fun matchesRelay(localSdp: String, remoteSdp: String, relayIp: String, relayPort: Int): Boolean {
    if (relayIp.isBlank() || relayPort !in 1..65535) return false
    val fields = Regex("\\s+")
    val remote = remoteSdp.trim().split(fields)
    if (remote.size < 8 || !remote[2].equals("udp", true) ||
        remote[4] != relayIp || remote[5].toIntOrNull() != relayPort || remote[6] != "typ") return false
    val local = localSdp.trim().split(fields)
    if (local.size < 8 || !local[2].equals("udp", true) || local[6] != "typ") return false
    return when (local[7]) {
        "host" -> local[4] == relayIp
        "prflx" -> true
        else -> false
    }
}

// Only the tsnet UDP endpoint is signaled to the browser. The native
// WebRTC peer learns the local relay via authenticated ICE checks.
fun withoutCandidates(sdp: String) = sdp.lineSequence()
    .filterNot { it.startsWith("a=candidate:", true) || it.startsWith("a=end-of-candidates") }
    .joinToString("\r\n").trimEnd() + "\r\n"

// Android may deliver candidates only through the trickle ICE callback.
fun withCandidates(sdp: String, gathered: List<Pair<Int, String>>): String {
    var media = -1
    val lines = sdp.trimEnd().lines().toMutableList()
    val result = mutableListOf<String>()
    fun appendCandidates() {
        gathered.filter { it.first == media }.forEach { (_, value) ->
            val line = "a=" + value.trim().removePrefix("a=")
            if (line.startsWith("a=candidate:") && line !in lines) result.add(line)
        }
    }
    for (line in lines) {
        if (line.startsWith("m=")) { appendCandidates(); media++ }
        if (line != "a=end-of-candidates") result.add(line)
    }
    appendCandidates()
    return result.joinToString("\r\n", postfix = "\r\n")
}

fun bridgeSdp(sdp: String, local: String, ip: String): Pair<String, String> {
    require(tailAddress(ip))
    var target = ""
    val output = sdp.lineSequence().mapNotNull { line ->
        when {
            line.startsWith("a=candidate:") -> {
                val f = line.split(' ')
                if (target.isNotEmpty() || f.size < 8 || !f[2].equals("udp", true) ||
                    f[4] != local || f[7] != "host" || f[5].toIntOrNull() !in 1..65535) null
                else {
                    target = "$local:${f[5]}"
                    "a=candidate:1 1 udp 2122260223 $ip 8444 typ host"
                }
            }
            line.startsWith("c=IN IP") -> "c=IN IP4 $ip"
            line.startsWith("a=rtcp:") -> "a=rtcp:9 IN IP4 0.0.0.0"
            else -> line
        }
    }.joinToString("\r\n").trimEnd() + "\r\n"
    check(target.isNotEmpty()) { "기기의 WebRTC IPv4 후보를 찾지 못했습니다." }
    return output to target
}

data class Limits(val waitMinutes: Int = 5, val sessionMinutes: Int = 30) {
    init {
        require(waitMinutes in 0..1440 && sessionMinutes in 0..1440)
    }
}

class Gate(private val password: String, private val limits: Limits = Limits(), private val clock: () -> Long) {
    private val random = SecureRandom()
    private var token = ""
    private var remote = ""
    private fun deadline(minutes: Int) = if (minutes == 0) Long.MAX_VALUE else clock() + minutes * 60_000L
    private var expiry = deadline(limits.waitMinutes)
    private var lastSeen = 0L
    private var paused = false
    private var failures = 0
    private var nextTry = 0L

    @Synchronized fun login(ip: String, input: String): String? {
        val now = clock()
        if (!tailAddress(ip) || now < nextTry || remainingMs() == 0L) return null
        // A closed tab loses its bearer token. Only a password can reclaim an idle session.
        if (token.isNotEmpty() && (!waiting() || password.isEmpty())) return null
        if (password.isNotEmpty() && !MessageDigest.isEqual(password.toByteArray(), input.toByteArray())) {
            if (++failures >= 5) {
                nextTry = now + 30_000
                failures = 0
            }
            return null
        }
        failures = 0
        remote = ip
        lastSeen = now
        paused = false
        if (token.isEmpty()) expiry = deadline(limits.sessionMinutes)
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        return token
    }

    // Allow three missed 5s checks before starting the return window.
    @Synchronized fun waiting() = token.isNotEmpty() && (paused || clock() - lastSeen >= 15_000L)
    @Synchronized fun viewing() = active() && !waiting()
    @Synchronized fun disconnect(ip: String, auth: String?): Boolean {
        if (!allows(ip, auth) || paused) return false
        paused = true
        lastSeen = clock()
        return true
    }
    @Synchronized fun remainingMs(): Long {
        val limit = if (waiting() && limits.waitMinutes != 0)
            minOf(expiry, lastSeen + (if (paused) 0L else 15_000L) + limits.waitMinutes * 60_000L) else expiry
        return if (limit == Long.MAX_VALUE) limit else (limit - clock()).coerceAtLeast(0L)
    }
    @Synchronized fun checkIn(ip: String, auth: String?, resume: Boolean = false): Boolean {
        if (!allows(ip, auth) || (paused && !resume)) return false
        paused = false
        lastSeen = clock()
        return true
    }
    @Synchronized fun active() = token.isNotEmpty() && remainingMs() > 0
    @Synchronized fun allows(ip: String, auth: String?) =
        active() && remote == ip && auth == "Bearer $token"
    @Synchronized fun close() { token = ""; expiry = 0 }
}
