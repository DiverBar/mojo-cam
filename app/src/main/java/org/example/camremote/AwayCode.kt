// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * Checks an away-access code (WireGuard settings made by tools/away/wg-phone.sh) before the app keeps it.
 * Design S2: the tunnel may reach ONLY the saved camera's address, so a code for another home, or one that
 * opens more than the camera, is refused. Plain text parsing (no WireGuard library), so it runs in laptop tests.
 * Never put the code itself in a message or a log: it holds this phone's private key.
 */
sealed interface AwayCodeResult {
    data class Ok(val text: String) : AwayCodeResult {
        override fun toString() = "Ok(<code hidden>)"   // keeps the private key out of logs and test output
    }
    object NotAwayCode : AwayCodeResult
    object WrongHome : AwayCodeResult
    object TooWide : AwayCodeResult
    object Broken : AwayCodeResult
}

fun isAwayCode(text: String): Boolean = text.trimStart().startsWith("[Interface]")

private class Section(val name: String) { val values = mutableListOf<Pair<String, String>>() }

private fun sections(text: String): List<Section> {
    val out = mutableListOf<Section>()
    for (raw in text.lines()) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) continue
        if (line.startsWith("[") && line.endsWith("]")) { out += Section(line.drop(1).dropLast(1).trim().lowercase()); continue }
        val eq = line.indexOf('=')
        if (eq <= 0 || out.isEmpty()) continue
        out.last().values += line.take(eq).trim().lowercase() to line.drop(eq + 1).trim()
    }
    return out
}

/** True when the IPv4 [cidr] (e.g. 192.168.0.0/24) includes [ip]. Anything else (IPv6, junk) is false. */
private fun covers(cidr: String, ip: Int): Boolean {
    val addr = ipv4(cidr.substringBefore('/')) ?: return false
    val bits = (if ('/' in cidr) cidr.substringAfter('/').toIntOrNull() else 32)?.takeIf { it in 0..32 } ?: return false
    val mask = if (bits == 0) 0 else -1 shl (32 - bits)
    return addr and mask == ip and mask
}

fun checkAwayCode(text: String, cameraHost: String): AwayCodeResult {
    if (!isAwayCode(text)) return AwayCodeResult.NotAwayCode
    val secs = sections(text)
    val iface = secs.filter { it.name == "interface" }
    val peers = secs.filter { it.name == "peer" }
    if (iface.size != 1 || peers.size != 1) return AwayCodeResult.Broken   // a second peer could open more
    fun Section.has(k: String) = values.any { it.first == k && it.second.isNotEmpty() }
    val i = iface[0]; val p = peers[0]
    val mojoSecs = secs.filter { it.name == "mojocam" }
    if (mojoSecs.size > 1 || (mojoSecs.size == 1 && parseHomeDesk(mojoSecs[0], i) == null)) return AwayCodeResult.Broken
    if (secs.any { it.name != "interface" && it.name != "peer" && it.name != "mojocam" }) return AwayCodeResult.Broken
    if (!i.has("privatekey") || !i.has("address") || !p.has("publickey") || !p.has("endpoint") || !p.has("allowedips"))
        return AwayCodeResult.Broken
    val cam = ipv4(cameraHost.substringBeforeLast(':')) ?: return AwayCodeResult.WrongHome
    val camText = cameraHost.substringBeforeLast(':')
    val allowed = p.values.filter { it.first == "allowedips" }.flatMap { it.second.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    if (allowed.none { covers(it, cam) }) return AwayCodeResult.WrongHome
    if (allowed.any { it != "$camText/32" }) return AwayCodeResult.TooWide
    return AwayCodeResult.Ok(text)
}

/** The home computer's addresses from the optional [MojoCam] section: "ip:port" each. */
data class HomeDesk(val home: String, val desk: String)

private fun portOk(p: String) = p.length in 1..5 && p.all { it in '0'..'9' } && p.toInt() in 1..65535

private fun isPrivate(ip: Int): Boolean {
    val a = ip ushr 24; val b = (ip ushr 16) and 255
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}

/** Home must be a private IPv4:port; Desk an IPv4:port in the tunnel address's /24, not the phone's own address. */
private fun parseHomeDesk(m: Section, iface: Section): HomeDesk? {
    val home = m.values.filter { it.first == "home" }.singleOrNull()?.second ?: return null
    val desk = m.values.filter { it.first == "desk" }.singleOrNull()?.second ?: return null
    val myAddr = iface.values.filter { it.first == "address" }.firstOrNull()?.second
        ?.substringBefore(',')?.trim()?.substringBefore('/')?.let { ipv4(it) } ?: return null
    val h = ipv4(home.substringBeforeLast(':', "")) ?: return null
    if (!isPrivate(h) || !portOk(home.substringAfterLast(':', ""))) return null
    val d = ipv4(desk.substringBeforeLast(':', "")) ?: return null
    if (!portOk(desk.substringAfterLast(':', "")) || d == myAddr || (d ushr 8) != (myAddr ushr 8)) return null
    return HomeDesk(home, desk)
}

/** The home computer's addresses, or null when the code has no valid [MojoCam] section. */
fun homeDeskOf(text: String): HomeDesk? {
    val secs = sections(text)
    val m = secs.filter { it.name == "mojocam" }.singleOrNull() ?: return null
    val i = secs.filter { it.name == "interface" }.singleOrNull() ?: return null
    return parseHomeDesk(m, i)
}

/** The code without its [MojoCam] section (WireGuard's parser refuses unknown sections). Use before Config.parse. */
fun withoutMojoSection(text: String): String {
    var inside = false
    return text.lines().filter { raw ->
        val line = raw.substringBefore('#').trim()
        if (line.startsWith("[") && line.endsWith("]")) inside = line.drop(1).dropLast(1).trim().equals("mojocam", ignoreCase = true)
        !(inside && line.isNotEmpty())
    }.joinToString("\n")
}

/** The same code with its app list replaced: the tunnel is only ever for [pkg] (CamRemote), whatever the code said. */
fun lockToApp(text: String, pkg: String): String {
    val kept = text.lines().filterNot {
        val k = it.substringBefore('=').trim().lowercase()
        it.contains('=') && (k == "includedapplications" || k == "excludedapplications")
    }
    val at = kept.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
    if (at < 0) return kept.joinToString("\n")
    return (kept.take(at + 1) + "IncludedApplications = $pkg" + kept.drop(at + 1)).joinToString("\n")
}

fun awayCodeProblemText(r: AwayCodeResult): String? = when (r) {
    AwayCodeResult.WrongHome -> "This code is for a different home or camera. Use the code from your own home computer."
    AwayCodeResult.TooWide -> "This code opens more than the camera. Ask your helper for a new code from the home computer."
    AwayCodeResult.Broken -> "That code didn't read correctly. Try scanning again."
    AwayCodeResult.NotAwayCode -> "That's not an away-access code. Scan the code on the home computer."
    is AwayCodeResult.Ok -> null
}
