// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

/**
 * Tiny HTTPS API (made secure by the caller with makeSecure). Every request needs the header
 * `Authorization: Bearer <viewer's key>`, a key on the camera's [ViewerStore] list whose access hasn't ended; an
 * address that keeps sending wrong keys is turned away for a while ([Lockout]) before any work is done. Then the
 * viewer's kind decides what it may ask ([viewerMay]: owners everything, guests only live view and status, and
 * listening if allowed; a guest invite not used yet only /viewers/claim):
 *   /start, /stop, /status  -> JSON (handled by [handler]); a guest's /status is [guestStatus] plus "you"
 *   /snapshot               -> newest camera picture as JPEG (header X-Rotation = degrees to turn it)
 *   /live[?fps=1..10]       -> endless MJPEG stream of camera pictures (~10 per second, or fps if given)
 *   /recordings             -> JSON list of recordings (handled by [handler])
 *   /recording/<id>         -> one recording as video/mp4, in pieces if the player asks (HTTP Range)
 *   POST /talk              -> the viewer's voice (16 kHz mono 16-bit PCM, chunked), played on the speaker
 *   POST /sound?name=…      -> a short attention sound (chime, whistle, beep) on the speaker
 *   /listen                 -> endless 16 kHz mono sound from the camera's microphone
 *   /motion                 -> GET motion settings; POST ?idle=&sensitivity=&areas=x,y,w,h;… to change them
 *   /rotate                 -> GET the picture's extra quarter turns; POST ?turns=0..3 to change them
 *   /events                 -> motion events, newest first (only those whose recording still exists)
 *   /viewers                -> the viewer list (no keys or hashes); "you" = the asking viewer's id
 *   POST /viewers/remove?id= -> removes that viewer at once (its open live view / listening stop too)
 *   POST /viewers/mykey?name= -> a phone on the shared key "Phones from before 1.0" gets its own key (once)
 *   POST /viewers/name?name= -> a phone names its own entry (after scanning a "Connect a viewer" code)
 *   POST /viewers/invite?name=&days=1|7|30|0&listen=0|1 -> an owner makes a one-time guest invite; the code is sent once
 *   POST /viewers/claim     -> with an invite code as the key: that phone gets its own guest key, once
 *   POST /viewers/remove-guests -> removes every guest and unused invite at once (their streams stop too)
 */
class CommandServer(
    port: Int,
    private val viewers: ViewerStore,   // read on every request, so Remove works at once
    private val lockout: Lockout,
    private val frames: FrameHub,
    private val library: RecordingLibrary = RecordingLibrary.NONE,
    private val talk: TalkSession? = null,
    private val mic: MicHub? = null,
    private val snapshotWaitMs: Long = 3_000,   // how long /snapshot waits for a fresh picture (the camera may be opening)
    private val motion: MotionEndpoint? = null,
    private val rotation: RotationEndpoint? = null,
    private val events: (() -> List<MotionEvent>)? = null,
    private val guestStatus: () -> String = { "{}" },   // what a guest may know: no battery, recording, storage, alerts
    private val handler: (String) -> String
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val addr = session.remoteIpAddress ?: "?"
        if (lockout.isLocked(addr)) return json(TOO_MANY, """{"error":"too many tries"}""")
        val given = session.headers["authorization"]   // NanoHTTPD lower-cases header names
        val viewer = given?.takeIf { it.startsWith("Bearer ") }?.let { viewers.find(it.removePrefix("Bearer ")) }
        if (viewer == null) {
            lockout.wrong(addr, given ?: "")
            return json(Response.Status.FORBIDDEN, """{"error":"bad key"}""")
        }
        lockout.right(addr)
        viewers.seen(viewer.id)
        val cmd = session.uri.trim('/')
        // The camera decides what each viewer may do; hiding buttons on a phone is only for looks.
        if (!viewerMay(viewer, cmd)) return json(Response.Status.FORBIDDEN, """{"error":"not allowed"}""")
        return when (cmd) {
            "snapshot" -> snapshot()
            "talk" -> talk(session)
            "sound" -> sound(session)
            "listen" -> listen(viewer)
            "viewers" -> viewerList(session, viewer)
            "viewers/remove" -> removeViewer(session)
            "viewers/mykey" -> myKey(session, viewer)
            "viewers/name" -> nameSelf(session, viewer)
            "viewers/invite" -> invite(session)
            "viewers/claim" -> claim(session, viewer)
            "viewers/remove-guests" -> removeGuests(session)
            "status" -> json(Response.Status.OK, if (viewer.role == ViewerRole.GUEST) withYou(guestStatus(), viewer) else handler(cmd))
            "motion" -> motion(session)
            "rotate" -> rotate(session)
            "events" -> events?.let { json(Response.Status.OK, eventsJson(it(), library.list().map { r -> r.name }.toSet())) }
                ?: json(Response.Status.NOT_FOUND, """{"error":"no events"}""")
            "live" -> newChunkedResponse(Response.Status.OK, "multipart/x-mixed-replace; boundary=$MJPEG_BOUNDARY", viewers.guard(viewer.id, cmd, MjpegInputStream(frames, liveIntervalMs(session.parameters["fps"]?.firstOrNull()))))
            else -> if (cmd.startsWith("recording/")) recording(cmd.removePrefix("recording/"), session.headers["range"])
                    else json(Response.Status.OK, handler(cmd))
        }
    }

    /** Plays the viewer's voice until it stops; one talker at a time (see [TalkSession]). */
    private fun talk(session: IHTTPSession): Response {
        val t = talk ?: return json(Response.Status.NOT_FOUND, """{"error":"no speaker"}""")
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        val chunked = session.headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
        val body: InputStream =
            if (chunked) ChunkedInputStream(session.inputStream)
            else LimitedInputStream(session.inputStream, session.headers["content-length"]?.toLongOrNull() ?: 0L)
        val reply = when (t.run(body)) {
            TalkResult.DONE -> json(Response.Status.OK, """{"ok":true}""")
            TalkResult.IDLE -> json(Response.Status.OK, """{"ok":true,"stopped":"idle"}""")
            TalkResult.LIMIT -> json(Response.Status.OK, """{"ok":true,"stopped":"limit"}""")
            TalkResult.BUSY -> json(Response.Status.CONFLICT, """{"error":"someone is already talking"}""")
        }
        return reply.apply { closeConnection(true) }   // the body may be partly unread; don't reuse the connection
    }

    /** Streams the microphone to this listener until it disconnects (it then leaves the hub). */
    private fun listen(viewer: Viewer): Response {
        val m = mic ?: return json(Response.Status.NOT_FOUND, """{"error":"no microphone"}""")
        val stream = ListenStream(m.join(44_100, listener = true), Resampler(44_100, 16_000))   // ~0.5 s queue
        return newChunkedResponse(Response.Status.OK, "audio/L16;rate=16000;channels=1", viewers.guard(viewer.id, "listen", stream))
    }

    /** GET: everyone on the list, without keys or hashes. */
    private fun viewerList(session: IHTTPSession, you: Viewer): Response {
        if (session.method != Method.GET) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use GET"}""")
        return json(Response.Status.OK, viewersJson(viewers.tidy(), you.id))
    }

    /** POST ?id=: removes one viewer. "This camera phone" can't be removed. */
    private fun removeViewer(session: IHTTPSession): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        val id = session.parameters["id"]?.firstOrNull()
        val v = id?.let { viewers.list.byId(it) } ?: return json(Response.Status.NOT_FOUND, """{"error":"no such viewer"}""")
        if (!v.removable) return json(Response.Status.CONFLICT, """{"error":"can't remove this one"}""")
        viewers.update { it.remove(v.id) }
        return json(Response.Status.OK, """{"ok":true}""")
    }

    /**
     * POST ?name=: "Get my own key". Only from the shared key of before 1.0, so one stolen own key can't be used to
     * make more keys that would outlive its removal. The new key is sent once; the camera keeps only its hash.
     */
    private fun myKey(session: IHTTPSession, caller: Viewer): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        if (caller.name != BEFORE_1_0_NAME) return json(Response.Status.CONFLICT, """{"error":"already has its own key"}""")
        val name = ownerName(session.parameters["name"]?.firstOrNull())
            ?: return json(Response.Status.BAD_REQUEST, """{"error":"bad name"}""")
        val (v, key) = viewers.addOwner(name)
        return json(Response.Status.OK, """{"id":"${jsonEscape(v.id)}","key":"$key"}""")
    }

    /** POST ?name=&days=&listen=: an owner's guest invite. The code is in the reply once; the camera keeps its hash. */
    private fun invite(session: IHTTPSession): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        val p = session.parameters
        val name = ownerName(p["name"]?.firstOrNull()) ?: return json(Response.Status.BAD_REQUEST, """{"error":"bad name"}""")
        val ends = p["days"]?.firstOrNull()?.toIntOrNull()?.let { guestEnds(it, System.currentTimeMillis()) }
            ?: return json(Response.Status.BAD_REQUEST, """{"error":"bad days"}""")
        val listen = p["listen"]?.firstOrNull() == "1"   // off unless ticked
        val (v, code) = viewers.invite(name, ends, listen)
            ?: return json(Response.Status.CONFLICT, """{"error":"too many invites"}""")
        return json(Response.Status.OK, """{"id":"${jsonEscape(v.id)}","code":"$code","ends":${v.endsMs},"listen":${v.listen}}""")
    }

    /** POST, with an invite code as the key: swaps it for the phone's own guest key, once. */
    private fun claim(session: IHTTPSession, invite: Viewer): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        val key = viewers.claim(invite.id) ?: return json(Response.Status.CONFLICT, """{"error":"invite already used"}""")
        return json(Response.Status.OK, """{"id":"${jsonEscape(invite.id)}","key":"$key","ends":${invite.endsMs},"listen":${invite.listen}}""")
    }

    /** POST: "Remove all guests". */
    private fun removeGuests(session: IHTTPSession): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        viewers.update { it.removeAllGuests() }
        return json(Response.Status.OK, """{"ok":true}""")
    }

    /** [base] (a JSON object) with "you" added: the guest's own access, so its phone can show "ends Fri Dec 4". */
    private fun withYou(base: String, v: Viewer): String {
        val you = """"you":{"role":"guest","ends":${v.endsMs},"listen":${v.listen}}"""
        val inner = base.trim().removePrefix("{").removeSuffix("}").trim()
        return if (inner.isEmpty()) "{$you}" else "{$inner,$you}"
    }

    /** Plays one of the [AttentionSounds] through the talk path (same busy rule and volume handling). */
    private fun sound(session: IHTTPSession): Response {
        val t = talk ?: return json(Response.Status.NOT_FOUND, """{"error":"no speaker"}""")
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        val pcm = session.parameters["name"]?.firstOrNull()?.let { AttentionSounds.pcm(it) }
            ?: return json(Response.Status.BAD_REQUEST, """{"error":"unknown sound"}""")
        return when (t.run(ByteArrayInputStream(pcm), what = session.parameters["name"]?.firstOrNull())) {
            TalkResult.BUSY -> json(Response.Status.CONFLICT, """{"error":"someone is already talking"}""")
            else -> json(Response.Status.OK, """{"ok":true}""")
        }
    }

    /** Reads at most [left] bytes from [source] (a normal, non-chunked request body). */
    private class LimitedInputStream(source: InputStream, private var left: Long) : FilterInputStream(source) {
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    /** Sends one recording, or the piece of it the player asked for. Only ids from [library] work. */
    private fun recording(idText: String, rangeHeader: String?): Response {
        val id = idText.toLongOrNull()
        val rec = id?.let { library.open(it) }
            ?: return json(Response.Status.NOT_FOUND, """{"error":"no such recording"}""")
        val size = rec.size
        return when (val r = parseRange(rangeHeader, size)) {
            ByteRange.Whole -> video(Response.Status.OK, rec, 0, size)
            is ByteRange.Part -> video(Response.Status.PARTIAL_CONTENT, rec, r.start, r.end - r.start + 1)
                .apply { addHeader("Content-Range", "bytes ${r.start}-${r.end}/$size") }
            ByteRange.Unsatisfiable -> {
                rec.close()
                json(Response.Status.RANGE_NOT_SATISFIABLE, """{"error":"bad range"}""")
                    .apply { addHeader("Content-Range", "bytes */$size") }
            }
        }
    }

    /** [length] bytes from [start]; the file is closed when the reply is sent or the viewer goes away. */
    private fun video(status: Response.Status, rec: OpenedRecording, start: Long, length: Long): Response {
        val body = object : FilterInputStream(rec.streamFrom(start)) {
            override fun close() { try { super.close() } finally { rec.close() } }
        }
        return newFixedLengthResponse(status, "video/mp4", body, length).apply { addHeader("Accept-Ranges", "bytes") }
    }

    private fun snapshot(): Response {
        frames.touch()   // tells the camera someone is watching, so it opens and starts making pictures
        // Wait for a fresh picture: the camera may have been asleep, and an old picture would mislead.
        val f = frames.awaitNewer(frames.latest()?.seq ?: 0L, snapshotWaitMs) ?: frames.latest()
            ?: return json(Response.Status.SERVICE_UNAVAILABLE, """{"error":"no frame yet"}""")
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(f.jpeg), f.jpeg.size.toLong())
            .apply { addHeader("X-Rotation", f.rotation.toString()) }
    }

    /** GET: the motion settings. POST with idle, sensitivity and areas: checks and saves them. */
    private fun motion(session: IHTTPSession): Response {
        val m = motion ?: return json(Response.Status.NOT_FOUND, """{"error":"no motion settings"}""")
        when (session.method) {
            Method.GET -> {}
            Method.POST -> {
                val p = session.parameters
                val idle = p["idle"]?.firstOrNull()?.let { s -> IdleSetting.values().firstOrNull { it.name.lowercase() == s } }
                val sensitivity = Sensitivity.parse(p["sensitivity"]?.firstOrNull())
                val areasText = p["areas"]?.firstOrNull()
                val areas = if (areasText == null) null else parseAreas(areasText)
                if (idle == null || sensitivity == null || areas == null) {
                    return json(Response.Status.BAD_REQUEST, """{"error":"bad motion settings"}""")
                }
                m.save(idle, sensitivity, areas)
            }
            else -> return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use GET or POST"}""")
        }
        val (i, s, a) = m.current()
        return json(Response.Status.OK, """{"idle":"${i.name.lowercase()}","sensitivity":"${s.name.lowercase()}","areas":"${formatAreas(a)}"}""")
    }

    /** GET: the "Rotate picture" quarter turns. POST ?turns=0..3: saves them. */
    private fun rotate(session: IHTTPSession): Response {
        val r = rotation ?: return json(Response.Status.NOT_FOUND, """{"error":"no rotation setting"}""")
        when (session.method) {
            Method.GET -> {}
            Method.POST -> {
                val turns = session.parameters["turns"]?.firstOrNull()?.toIntOrNull()
                if (turns == null || turns !in 0..3) return json(Response.Status.BAD_REQUEST, """{"error":"bad rotate"}""")
                r.save(turns)
            }
            else -> return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use GET or POST"}""")
        }
        return json(Response.Status.OK, """{"rotate":${r.current()}}""")
    }

    /** POST ?name=: renames the asking phone's own entry; not the shared key's or the camera phone's. */
    private fun nameSelf(session: IHTTPSession, caller: Viewer): Response {
        if (session.method != Method.POST) return json(Response.Status.METHOD_NOT_ALLOWED, """{"error":"use POST"}""")
        if (caller.name == BEFORE_1_0_NAME || !caller.removable) return json(Response.Status.CONFLICT, """{"error":"can't rename this one"}""")
        val name = ownerName(session.parameters["name"]?.firstOrNull())
            ?: return json(Response.Status.BAD_REQUEST, """{"error":"bad name"}""")
        viewers.update { it.rename(caller.id, name) }   // never puts back an entry removed meanwhile
        return json(Response.Status.OK, """{"ok":true}""")
    }

    private fun json(status: Response.IStatus, body: String) =
        newFixedLengthResponse(status, "application/json", body)

    /** NanoHTTPD 2.3.1 has no 429 status of its own. */
    private object TOO_MANY : Response.IStatus {
        override fun getDescription() = "429 Too Many Requests"
        override fun getRequestStatus() = 429
    }
}
