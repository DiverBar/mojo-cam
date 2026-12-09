// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/** Runs the real web server on this computer (random free port) and talks to it over HTTP. */
class CommandServerTest {

    private val currentKey = "k".repeat(43)   // the owner "me"
    private val wrongKey = "w".repeat(43)
    private val guestKey = "g".repeat(43)
    private lateinit var viewers: ViewerStore
    @Volatile private var skewMs = 0L   // moves the viewer list's clock forward (ended access)
    private val RIGHT = "\u0000right"   // stands for "the current key" in the helpers below
    private lateinit var hub: FrameHub
    private lateinit var server: CommandServer
    @Volatile private var lastCmd: String? = null

    /** Pretend recordings: only id 7 exists. Counts how often an opened recording gets closed. */
    private inner class FakeLibrary : RecordingLibrary {
        var data = ByteArray(100) { it.toByte() }
        @Volatile var closed = 0
        override fun list() = listOf(RecordingInfo(7, "rec_7.mp4", 0, 0, data.size.toLong()))
        override fun open(id: Long): OpenedRecording? = if (id != 7L) null else object : OpenedRecording {
            override val size: Long get() = data.size.toLong()
            override fun streamFrom(offset: Long) = ByteArrayInputStream(data, offset.toInt(), data.size - offset.toInt())
            override fun close() { closed++ }
        }
    }
    private val fake = FakeLibrary()

    class FakeMotion : MotionEndpoint {
        var state = Triple(IdleSetting.OFF, Sensitivity.MEDIUM, emptyList<MotionArea>())
        var saves = 0
        override fun current() = state
        override fun save(idle: IdleSetting, sensitivity: Sensitivity, areas: List<MotionArea>) {
            saves++; state = Triple(idle, sensitivity, areas)
        }
    }
    private val motion = FakeMotion()

    class FakeRotation : RotationEndpoint {
        var turns = 0
        var saves = 0
        override fun current() = turns
        override fun save(turns: Int) { saves++; this.turns = turns }
    }
    private val rotation = FakeRotation()
    private var eventList = listOf(
        MotionEvent(1, 1000, 12, "rec_7.mp4", 0, false),
        MotionEvent(2, 3000, 8, "gone.mp4", 0, false),
        MotionEvent(3, 2000, 0, "rec_7.mp4", 40, true)
    )
    private val speaker = TalkTest.FakeSpeaker()
    private val talk = TalkSession(speaker)
    private val micHub = MicHub({ MicHubTest.FakeSource() }, lingerMs = 100)

    @Before fun startServer() {
        hub = FrameHub()
        viewers = ViewerStore({ null }, {}, { System.currentTimeMillis() + skewMs })
        viewers.update { it.add(Viewer("me", "Me", ViewerRole.OWNER, keyHash(currentKey), 0)) }
        server = CommandServer(0, viewers, Lockout(System::currentTimeMillis), hub, fake, talk, micHub, snapshotWaitMs = 1_000, motion = motion, rotation = rotation, events = { eventList },
            guestStatus = { """{"live":true,"mode":"watch","rotate":1,"build":"t"}""" }) { cmd -> lastCmd = cmd; """{"ok":true}""" }
        server.start()
    }

    @After fun stopServer() { server.stop() }

    private class Reply(val code: Int, val contentType: String?, val headers: Map<String?, List<String>>, val body: ByteArray) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }

    /** A connection to [path] carrying `Authorization: Bearer <auth>` (none when [auth] is null). */
    private fun conn(path: String, auth: String?, port: Int = server.listeningPort): HttpURLConnection =
        (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            val k = if (auth == RIGHT) currentKey else auth
            if (k != null) setRequestProperty("Authorization", "Bearer $k")
        }

    private fun get(path: String, range: String? = null, auth: String? = RIGHT): Reply {
        val c = conn(path, auth)
        c.connectTimeout = 2000; c.readTimeout = 2000
        if (range != null) c.setRequestProperty("Range", range)
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return Reply(code, c.contentType, c.headerFields, body).also { c.disconnect() }
    }

    /** Opens a connection without reading the (endless) body. */
    private fun open(path: String): HttpURLConnection =
        conn(path, RIGHT).apply {
            connectTimeout = 2000; readTimeout = 2000
        }

    @Test fun snapshot_wrongKey_is403() { assertEquals(403, get("/snapshot", auth = wrongKey).code) }

    @Test fun snapshot_missingKey_is403() { assertEquals(403, get("/snapshot", auth = null).code) }

    @Test fun snapshot_noFrame_is503AndTouches() {
        val r = get("/snapshot")
        assertEquals(503, r.code)
        assertTrue(String(r.body).contains("no frame yet"))
        assertTrue(hub.wanted())
    }

    @Test fun snapshot_returnsLatestJpeg() {
        hub.publish(byteArrayOf(9, 8, 7), 90)
        val r = get("/snapshot")
        assertEquals(200, r.code)
        assertEquals("image/jpeg", r.contentType)
        assertEquals("90", r.header("X-Rotation"))
        assertArrayEquals(byteArrayOf(9, 8, 7), r.body)
    }

    // The camera may have been asleep: a snapshot must be a fresh picture, not the last one from before.
    @Test fun snapshotWaitsForNewFrame() {
        hub.publish(byteArrayOf(1), 0)
        Thread { Thread.sleep(300); hub.publish(byteArrayOf(2), 0) }.start()
        val r = get("/snapshot")
        assertEquals(200, r.code)
        assertArrayEquals(byteArrayOf(2), r.body)
    }

    private fun post(path: String, auth: String? = RIGHT): Reply {
        val c = conn(path, auth)
        c.connectTimeout = 2000; c.readTimeout = 2000
        c.requestMethod = "POST"; c.doOutput = true
        c.outputStream.close()
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return Reply(code, c.contentType, c.headerFields, body).also { c.disconnect() }
    }

    @Test fun motionGet_returnsCurrent() {
        motion.state = Triple(IdleSetting.WATCH, Sensitivity.HIGH, listOf(MotionArea(0.1f, 0.2f, 0.3f, 0.4f)))
        val r = get("/motion")
        assertEquals(200, r.code)
        assertEquals("""{"idle":"watch","sensitivity":"high","areas":"0.100,0.200,0.300,0.400"}""", String(r.body))
    }

    @Test fun motionPost_valid_saves() {
        val r = post("/motion?idle=watch&sensitivity=low&areas=0,0,0.5,0.5")
        assertEquals(200, r.code)
        assertEquals(Triple(IdleSetting.WATCH, Sensitivity.LOW, listOf(MotionArea(0f, 0f, 0.5f, 0.5f))), motion.state)
        assertTrue(String(r.body).contains(""""sensitivity":"low""""))
    }

    @Test fun motionPost_invalid_is400_keepsOld() {
        val six = List(6) { "0,0,0.1,0.1" }.joinToString(";")
        assertEquals(400, post("/motion?idle=watch&sensitivity=low&areas=$six").code)
        assertEquals(400, post("/motion?idle=banana&sensitivity=low&areas=").code)
        assertEquals(0, motion.saves)
    }

    @Test fun motionPost_missingField_is400() {
        assertEquals(400, post("/motion?idle=watch&areas=").code)
        assertEquals(0, motion.saves)
    }

    @Test fun motion_wrongKey_is403() { assertEquals(403, get("/motion", auth = wrongKey).code) }

    @Test fun rotateGet_returnsCurrent() {
        rotation.turns = 2
        val r = get("/rotate")
        assertEquals(200, r.code)
        assertEquals("""{"rotate":2}""", String(r.body))
    }

    @Test fun rotatePost_valid_saves() {
        val r = post("/rotate?turns=1")
        assertEquals(200, r.code)
        assertEquals(1, rotation.turns)
        assertEquals("""{"rotate":1}""", String(r.body))
    }

    @Test fun rotatePost_outOfRange_is400() {
        listOf("turns=4", "turns=-1", "turns=x", "").forEach {
            assertEquals("for '$it'", 400, post("/rotate?$it").code)
        }
        assertEquals(0, rotation.saves)
    }

    @Test fun rotate_wrongKey_is403() { assertEquals(403, get("/rotate", auth = wrongKey).code) }

    @Test fun events_listsNewestFirst_onlyExistingRecordings() {
        val r = get("/events")
        assertEquals(200, r.code)
        assertEquals(
            """[{"id":3,"time":2000,"seconds":0,"recording":"rec_7.mp4","offset":40,"manual":true},""" +
                """{"id":1,"time":1000,"seconds":12,"recording":"rec_7.mp4","offset":0,"manual":false}]""",
            String(r.body)
        )
    }

    @Test fun events_wrongKey_is403() { assertEquals(403, get("/events", auth = wrongKey).code) }

    @Test fun events_noSource_is404() {
        val bare = CommandServer(0, viewers, Lockout(System::currentTimeMillis), hub) { """{"ok":true}""" }.also { it.start() }
        try {
            val c = conn("/events", RIGHT, bare.listeningPort)
            assertEquals(404, c.responseCode)
        } finally { bare.stop() }
    }

    @Test fun noHeaderIsRefused() { assertEquals(403, get("/status", auth = null).code) }

    @Test fun oldPinParameterIsRefused() { assertEquals(403, get("/status?pin=123456", auth = null).code) }

    @Test fun sixthWrongKeyIsLockedOut() {
        repeat(5) { assertEquals(403, get("/status", auth = "guess$it".padEnd(43, 'x')).code) }   // 5 different guesses
        assertEquals(429, get("/status").code)   // even the right key, while locked
        assertEquals(null, lastCmd)               // no handler work for refused requests
    }

    // An old viewer after "Disconnect all viewers": the same stale key over and over must not lock it out.
    @Test fun staleViewerIsNotLockedOut() {
        repeat(20) { assertEquals(403, get("/status", auth = wrongKey).code) }
        assertEquals(200, get("/status").code)
    }

    @Test fun removedViewerIsRefusedAtOnce() {
        val other = "n".repeat(43)
        viewers.update { it.add(Viewer("n", "N", ViewerRole.OWNER, keyHash(other), 0)) }
        assertEquals(200, get("/status").code)
        viewers.update { it.remove("me") }
        assertEquals(403, get("/status").code)
        assertEquals(200, get("/status", auth = other).code)   // nobody else has to scan again
    }

    @Test fun otherCommands_stillGoToHandler() {
        val r = get("/status")
        assertEquals(200, r.code)
        assertEquals("status", lastCmd)
    }

    @Test fun live_wrongKey_is403() { assertEquals(403, get("/live", auth = wrongKey).code) }

    @Test fun live_streamsFrames() {
        hub.publish(byteArrayOf(5, 6), 0)
        val c = open("/live")
        assertTrue(c.contentType.startsWith("multipart/x-mixed-replace; boundary=camremoteframe"))
        assertArrayEquals(byteArrayOf(5, 6), MjpegReader(c.inputStream).nextFrame()!!.jpeg)
        c.disconnect()
    }

    @Test fun live_acceptsFps() {   // a 0.8 viewer away from home asks for fewer pictures
        hub.publish(byteArrayOf(8, 9), 0)
        val c = open("/live?fps=3")
        assertEquals(200, c.responseCode)
        assertArrayEquals(byteArrayOf(8, 9), MjpegReader(c.inputStream).nextFrame()!!.jpeg)
        c.disconnect()
    }

    @Test fun live_junkFpsStillStreams() {
        hub.publish(byteArrayOf(1), 0)
        for (q in listOf("abc", "0", "-5", "1000", "")) {
            val c = open("/live?fps=$q")
            assertEquals("fps=$q", 200, c.responseCode)
            assertArrayEquals(byteArrayOf(1), MjpegReader(c.inputStream).nextFrame()!!.jpeg)
            c.disconnect()
        }
    }

    private fun waitUntil(ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue("condition not met within $ms ms", cond())
    }

    @Test fun recording_wrongKey_403NoBody() {
        val r = get("/recording/7", auth = wrongKey)
        assertEquals(403, r.code)
        assertFalse(String(r.body, Charsets.ISO_8859_1).contains("\u0000\u0001\u0002"))
    }

    @Test fun recording_unknownId_404() { assertEquals(404, get("/recording/8").code) }

    @Test fun recording_whole_200() {
        val r = get("/recording/7")
        assertEquals(200, r.code)
        assertEquals("video/mp4", r.contentType)
        assertEquals("bytes", r.header("Accept-Ranges"))
        assertEquals(100, r.body.size)
    }

    @Test fun recording_range_206() {
        val r = get("/recording/7", range = "bytes=10-19")
        assertEquals(206, r.code)
        assertEquals("bytes 10-19/100", r.header("Content-Range"))
        assertArrayEquals(ByteArray(10) { (it + 10).toByte() }, r.body)
    }

    @Test fun recording_badRange_416() {
        val r = get("/recording/7", range = "bytes=200-")
        assertEquals(416, r.code)
        assertEquals("bytes */100", r.header("Content-Range"))
    }

    @Test fun recording_clientDisconnect_closesStream() {
        fake.data = ByteArray(8 * 1024 * 1024)
        val c = open("/recording/7")
        c.inputStream.read(ByteArray(10))
        c.disconnect()
        waitUntil(3000) { fake.closed == 1 }
    }

    @Test fun recordings_goesToHandler() {
        get("/recordings")
        assertEquals("recordings", lastCmd)
    }

    /** A chunked POST like the viewer sends; returns the open connection after writing [chunks]. */
    private fun startPost(path: String, chunks: List<ByteArray>, auth: String? = RIGHT): HttpURLConnection {
        val c = conn(path, auth)
        c.connectTimeout = 2000; c.readTimeout = 4000
        c.requestMethod = "POST"; c.doOutput = true
        c.setChunkedStreamingMode(1000)
        chunks.forEach { c.outputStream.write(it); c.outputStream.flush() }
        return c
    }

    private fun finish(c: HttpURLConnection): Reply {
        c.outputStream.close()
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return Reply(code, c.contentType, c.headerFields, body).also { c.disconnect() }
    }

    @Test fun talk_playsBodyInOrder() {
        val chunks = List(3) { n -> ByteArray(1000) { (it + n).toByte() } }
        val r = finish(startPost("/talk", chunks))
        assertEquals(200, r.code)
        assertTrue(String(r.body).contains("\"ok\":true"))
        assertArrayEquals(chunks.reduce { a, b -> a + b }, speaker.bytes.toByteArray())
        assertEquals(listOf("start", "stop"), speaker.log)
    }

    @Test fun talk_wrongKey_403_nothingPlayed() {
        val r = finish(startPost("/talk", listOf(ByteArray(100)), auth = wrongKey))
        assertEquals(403, r.code)
        assertTrue(speaker.log.isEmpty())
        assertEquals(0, speaker.bytes.size())
    }

    @Test fun talk_busy_409() {
        val first = startPost("/talk", listOf(ByteArray(100)))
        waitUntil(2000) { talk.isTalking }
        val second = finish(startPost("/talk", listOf(ByteArray(100))))
        assertEquals(409, second.code)
        assertTrue(String(second.body).contains("someone is already talking"))
        val r = finish(first)
        assertEquals(200, r.code)
        assertEquals(listOf("start", "stop"), speaker.log)
    }

    @Test fun talk_get_notAllowed() {
        assertEquals(405, get("/talk").code)
        assertTrue(speaker.log.isEmpty())
    }

    private fun postEmpty(path: String, auth: String? = RIGHT): Reply {
        val c = conn(path, auth)
        c.connectTimeout = 2000; c.readTimeout = 4000
        c.requestMethod = "POST"; c.doOutput = true
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return Reply(code, c.contentType, c.headerFields, body).also { c.disconnect() }
    }

    @Test fun sound_playsChime() {
        val r = postEmpty("/sound?name=chime")
        assertEquals(200, r.code)
        assertArrayEquals(AttentionSounds.pcm("chime"), speaker.bytes.toByteArray())
        assertEquals(listOf("start", "stop"), speaker.log)
    }

    @Test fun sound_unknownName_400() {
        assertEquals(400, postEmpty("/sound?name=siren").code)
        assertTrue(speaker.log.isEmpty())
    }

    @Test fun sound_wrongKey_403() {
        assertEquals(403, postEmpty("/sound?name=chime", auth = wrongKey).code)
        assertTrue(speaker.log.isEmpty())
    }

    @Test fun sound_busy_409() {
        val first = startPost("/talk", listOf(ByteArray(100)))
        waitUntil(2000) { talk.isTalking }
        assertEquals(409, postEmpty("/sound?name=beep").code)
        assertEquals(200, finish(first).code)
    }

    @Test fun sound_get_405() { assertEquals(405, get("/sound?name=chime").code) }

    @Test fun listen_streamsAudio() {
        val c = open("/listen")
        assertTrue(c.contentType, c.contentType.startsWith("audio/L16;rate=16000"))
        val buf = ByteArray(3200)
        var got = 0
        val input = c.inputStream
        while (got < buf.size) { val n = input.read(buf, got, buf.size - got); assertTrue(n > 0); got += n }
        assertEquals(1, micHub.listeners)
        c.disconnect()
        waitUntil(3000) { micHub.listeners == 0 }
    }

    @Test fun listen_wrongKey_403_noFeed() {
        assertEquals(403, get("/listen", auth = wrongKey).code)
        assertEquals(0, micHub.listeners)
        assertFalse(micHub.micOpen)
    }

    // ---- Viewers and guests, stage 1 ----

    private fun addGuest(listen: Boolean = false, ends: Long = 0) =
        viewers.update { it.add(Viewer("guest", "Coworker", ViewerRole.GUEST, keyHash(guestKey), 0, endsMs = ends, listen = listen)) }

    private fun addBefore10(key: String) =
        viewers.update { it.add(Viewer("old", BEFORE_1_0_NAME, ViewerRole.OWNER, keyHash(key), 0)) }

    @Test fun guest_mayWatchAndAskStatus() {
        addGuest()
        hub.publish(byteArrayOf(4), 0)
        assertEquals(200, get("/status", auth = guestKey).code)
        val c = conn("/live", guestKey).apply { connectTimeout = 2000; readTimeout = 2000 }
        assertArrayEquals(byteArrayOf(4), MjpegReader(c.inputStream).nextFrame()!!.jpeg)
        c.disconnect()
    }

    @Test fun guest_refusedEverythingElse_cameraChecksNotTheButtons() {
        addGuest()
        lastCmd = null
        for (path in listOf("/recordings", "/recording/7", "/events", "/motion", "/rotate", "/snapshot", "/start", "/stop", "/viewers", "/listen")) {
            val r = get(path, auth = guestKey)
            assertEquals(path, 403, r.code)
            assertTrue(path, String(r.body).contains("not allowed"))
        }
        assertEquals(403, post("/talk", auth = guestKey).code)
        assertEquals(403, post("/sound?name=chime", auth = guestKey).code)
        assertEquals(403, post("/viewers/remove?id=me", auth = guestKey).code)
        assertEquals(403, post("/viewers/mykey?name=x", auth = guestKey).code)
        assertEquals(null, lastCmd)                 // nothing reached the camera
        assertEquals(0, speaker.bytes.size())
        assertEquals(200, get("/status", auth = guestKey).code)   // a known key asking too much is not locked out
        assertEquals(200, get("/status").code)                    // and the owner is unaffected
    }

    @Test fun guest_listenOnlyWhenAllowed() {
        addGuest(listen = true)
        val c = conn("/listen", guestKey).apply { connectTimeout = 2000; readTimeout = 2000 }
        assertEquals(200, c.responseCode)
        c.disconnect()
        waitUntil(3000) { micHub.listeners == 0 }
    }

    @Test fun ended_guestIsRefused() {
        addGuest(ends = System.currentTimeMillis() + 60_000)
        assertEquals(200, get("/status", auth = guestKey).code)
        skewMs = 61_000
        assertEquals(403, get("/status", auth = guestKey).code)
    }

    @Test fun viewers_listsEveryoneWithoutKeys() {
        addGuest()
        val r = get("/viewers")
        assertEquals(200, r.code)
        val body = String(r.body)
        assertTrue(body, body.startsWith("""{"you":"me","viewers":["""))
        assertTrue(body, body.contains(""""id":"guest","name":"Coworker","role":"guest""""))
        assertTrue(body, body.contains(""""id":"me","name":"Me","role":"owner""""))
        assertFalse(body.contains(keyHash(currentKey))); assertFalse(body.contains(keyHash(guestKey)))
        assertEquals(405, post("/viewers").code)
    }

    @Test fun viewers_nameIsEscaped() {
        viewers.update { it.add(Viewer("q", "Say \"hi\"\n", ViewerRole.OWNER, keyHash("q"), 0)) }
        assertTrue(String(get("/viewers").body).contains(""""name":"Say \"hi\"\u000a""""))
    }

    @Test fun remove_one() {
        addGuest()
        assertEquals(200, get("/status", auth = guestKey).code)
        val r = post("/viewers/remove?id=guest")
        assertEquals(200, r.code)
        assertEquals(403, get("/status", auth = guestKey).code)
        assertEquals(200, get("/status").code)
    }

    @Test fun remove_unknown404_cameraPhone409_get405() {
        viewers.update { it.add(Viewer("cam", THIS_CAMERA_NAME, ViewerRole.OWNER, keyHash("c"), 0, removable = false)) }
        assertEquals(404, post("/viewers/remove?id=nobody").code)
        assertEquals(404, post("/viewers/remove").code)
        assertEquals(409, post("/viewers/remove?id=cam").code)
        assertEquals(405, get("/viewers/remove?id=cam").code)
        assertTrue(viewers.list.byId("cam") != null)
    }

    // The user's case: cut off the coworker while they are watching. Their open live view stops within a second.
    @Test fun remove_stopsAnOpenLiveViewWithinASecond() {
        addGuest()
        val publishing = java.util.concurrent.atomic.AtomicBoolean(true)
        val feeder = Thread { var i = 0; while (publishing.get()) { hub.publish(byteArrayOf((i++).toByte()), 0); Thread.sleep(50) } }.apply { start() }
        try {
            val c = conn("/live", guestKey).apply { connectTimeout = 2000; readTimeout = 3000 }
            val reader = MjpegReader(c.inputStream)
            assertNotNull(reader.nextFrame())
            val mine = open("/live"); val myReader = MjpegReader(mine.inputStream)
            assertNotNull(myReader.nextFrame())
            assertEquals(200, post("/viewers/remove?id=guest").code)
            val start = System.currentTimeMillis()
            var frames = 0
            while (reader.nextFrame() != null) frames++
            assertTrue("stream ended after ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 1_000)
            assertNotNull(myReader.nextFrame())   // the owner's own live view keeps going
            c.disconnect(); mine.disconnect()
        } finally { publishing.set(false); feeder.join() }
    }

    @Test fun remove_stopsListening() {
        addGuest(listen = true)
        val c = conn("/listen", guestKey).apply { connectTimeout = 2000; readTimeout = 3000 }
        c.inputStream.read(ByteArray(100))
        assertEquals(1, micHub.listeners)
        assertEquals(200, post("/viewers/remove?id=guest").code)
        waitUntil(1_500) { micHub.listeners == 0 }
        c.disconnect()
    }

    @Test fun mykey_fromTheSharedKey_givesAWorkingOwnKey() {
        val shared = "s".repeat(43)
        addBefore10(shared)
        val r = post("/viewers/mykey?name=Mike%27s%20phone", auth = shared)
        assertEquals(200, r.code)
        val key = Regex(""""key":"([A-Za-z0-9_-]{43})"""").find(String(r.body))!!.groupValues[1]
        val v = viewers.find(key)!!
        assertEquals("Mike's phone", v.name); assertEquals(ViewerRole.OWNER, v.role)
        assertEquals(200, get("/status", auth = key).code)
        assertEquals(200, get("/status", auth = shared).code)    // the other old phone still works
        assertEquals(409, post("/viewers/mykey?name=again", auth = key).code)   // one own key per phone
    }

    @Test fun mykey_badName400_get405_ownerWithOwnKey409() {
        val shared = "s".repeat(43)
        addBefore10(shared)
        assertEquals(400, post("/viewers/mykey", auth = shared).code)
        assertEquals(400, post("/viewers/mykey?name=%20", auth = shared).code)
        assertEquals(400, post("/viewers/mykey?name=This%20camera%20phone", auth = shared).code)
        assertEquals(405, get("/viewers/mykey?name=x", auth = shared).code)
        assertEquals(409, post("/viewers/mykey?name=x").code)   // "me" already has its own key
        assertEquals(2, viewers.list.items.size)
    }

    @Test fun name_aNewPhoneNamesItself() {
        val k = "p".repeat(43)
        viewers.update { it.add(Viewer("new", NEW_PHONE_NAME, ViewerRole.OWNER, keyHash(k), 0)) }
        assertEquals(200, post("/viewers/name?name=Wife%27s%20phone", auth = k).code)
        assertEquals("Wife's phone", viewers.list.byId("new")!!.name)
        assertEquals("Me", viewers.list.byId("me")!!.name)   // only its own entry
    }

    @Test fun name_refusedForSharedAndCameraEntries_badName400_get405_guest403() {
        val shared = "s".repeat(43); val cam = "c".repeat(43)
        addBefore10(shared)
        viewers.update { it.add(Viewer("cam", THIS_CAMERA_NAME, ViewerRole.OWNER, keyHash(cam), 0, removable = false)) }
        assertEquals(409, post("/viewers/name?name=x", auth = shared).code)
        assertEquals(409, post("/viewers/name?name=x", auth = cam).code)
        assertEquals(400, post("/viewers/name?name=%20").code)
        assertEquals(400, post("/viewers/name").code)
        assertEquals(405, get("/viewers/name?name=x").code)
        addGuest()
        assertEquals(403, post("/viewers/name?name=x", auth = guestKey).code)
        assertEquals("Me", viewers.list.byId("me")!!.name)
    }

    // ---- Viewers and guests, stage 2: invites ----

    private fun field(body: String, name: String): String? =
        Regex("\"$name\":(\"([^\"]*)\"|[^,}]+)").find(body)?.let { it.groups[2]?.value ?: it.groups[1]!!.value }

    /** An owner invites, the guest's phone claims: returns the guest's own key. */
    private fun invitedGuest(days: Int = 0, listen: Boolean = false): String {
        val inv = post("/viewers/invite?name=Mike&days=$days&listen=${if (listen) 1 else 0}")
        assertEquals(String(inv.body), 200, inv.code)
        val claim = post("/viewers/claim", auth = field(String(inv.body), "code"))
        assertEquals(String(claim.body), 200, claim.code)
        return field(String(claim.body), "key")!!
    }

    @Test fun ownerMakesInvite() {
        val before = System.currentTimeMillis()
        val r = post("/viewers/invite?name=Mike&days=7")
        assertEquals(200, r.code)
        val body = String(r.body)
        assertEquals(43, field(body, "code")!!.length)
        val ends = field(body, "ends")!!.toLong()
        assertTrue(ends in before + 7 * 86_400_000L..System.currentTimeMillis() + 7 * 86_400_000L)
        assertEquals("false", field(body, "listen"))
        assertFalse(viewers.list.byId(field(body, "id")!!)!!.claimed)
    }

    @Test fun inviteRefusesBadInput() {
        assertTrue(String(post("/viewers/invite?name=&days=1").body).contains("bad name"))
        assertEquals(400, post("/viewers/invite?name=&days=1").code)
        assertEquals(400, post("/viewers/invite?name=$BEFORE_1_0_NAME&days=1".replace(" ", "%20")).code)
        val r = post("/viewers/invite?name=Mike&days=2")
        assertEquals(400, r.code); assertTrue(String(r.body).contains("bad days"))
        assertEquals(400, post("/viewers/invite?name=Mike").code)
        assertEquals(405, get("/viewers/invite?name=Mike&days=1").code)
        repeat(MAX_OPEN_INVITES) { assertEquals(200, post("/viewers/invite?name=g$it&days=1").code) }
        val full = post("/viewers/invite?name=more&days=1")
        assertEquals(409, full.code); assertTrue(String(full.body).contains("too many invites"))
    }

    @Test fun guestCantInvite() {
        val g = invitedGuest()
        val r = post("/viewers/invite?name=Friend&days=1", auth = g)
        assertEquals(403, r.code); assertTrue(String(r.body).contains("not allowed"))
        assertEquals(403, post("/viewers/remove-guests", auth = g).code)
    }

    @Test fun claimWorksOnce() {
        val code = field(String(post("/viewers/invite?name=Mike&days=1").body), "code")!!
        val first = post("/viewers/claim", auth = code)
        assertEquals(200, first.code)
        assertEquals(43, field(String(first.body), "key")!!.length)
        val again = post("/viewers/claim", auth = code)   // a photo of the used code
        assertEquals(403, again.code); assertTrue(String(again.body).contains("bad key"))
        // two phones claiming the same fresh invite at the same moment: exactly one gets in
        val code2 = field(String(post("/viewers/invite?name=Ann&days=1").body), "code")!!
        val codes = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val gate = java.util.concurrent.CountDownLatch(1)
        val ts = (1..4).map { Thread { gate.await(); codes += post("/viewers/claim", auth = code2).code }.apply { start() } }
        gate.countDown(); ts.forEach { it.join() }
        assertEquals(codes.toString(), 1, codes.count { it == 200 })
        assertTrue(codes.toString(), codes.all { it == 200 || it == 409 || it == 403 })
    }

    @Test fun inviteCodeCantWatch() {
        val code = field(String(post("/viewers/invite?name=Mike&days=1").body), "code")!!
        for (path in listOf("/live", "/status", "/snapshot", "/viewers")) {
            val r = get(path, auth = code)
            assertEquals(path, 403, r.code); assertTrue(path, String(r.body).contains("not allowed"))
        }
        assertEquals(200, post("/viewers/claim", auth = code).code)   // and asking didn't use it up or lock it out
    }

    @Test fun guestMayOnlyWatch() {
        val g = invitedGuest()
        hub.publish(byteArrayOf(5), 0)
        assertEquals(200, get("/status", auth = g).code)
        val c = conn("/live", g).apply { connectTimeout = 2000; readTimeout = 2000 }
        assertArrayEquals(byteArrayOf(5), MjpegReader(c.inputStream).nextFrame()!!.jpeg)
        c.disconnect()
        lastCmd = null
        for (path in listOf("/snapshot", "/recordings", "/recording/7", "/start", "/stop", "/motion", "/rotate", "/events", "/viewers")) {
            assertEquals(path, 403, get(path, auth = g).code)
        }
        assertEquals(403, post("/talk", auth = g).code)
        assertEquals(403, post("/sound?name=chime", auth = g).code)
        assertEquals(403, post("/viewers/claim", auth = g).code)
        assertEquals(null, lastCmd)
    }

    @Test fun guestListenOnlyIfTicked() {
        assertEquals(403, get("/listen", auth = invitedGuest(listen = false)).code)
        val c = conn("/listen", invitedGuest(listen = true)).apply { connectTimeout = 2000; readTimeout = 2000 }
        assertEquals(200, c.responseCode)
        c.disconnect()
        waitUntil(3000) { micHub.listeners == 0 }
    }

    @Test fun guestStatusIsTrimmed() {
        val r = get("/status", auth = invitedGuest(days = 7, listen = true))
        assertEquals(200, r.code)
        val body = String(r.body)
        assertTrue(body, body.contains(""""you":{"role":"guest","ends":"""))
        assertTrue(body, body.contains(""""listen":true}"""))
        assertTrue(body, body.contains(""""live":true"""))
        for (f in listOf("recording", "battery", "freeMb", "storage", "listeners", "talking", "motion", "motionNow", "motionCheck", "camera", "sound", "error", "ok")) {
            assertFalse(f, body.contains("\"$f\":"))
        }
    }

    @Test fun ownerStatusUnchanged() {
        assertEquals("""{"ok":true}""", String(get("/status").body))
    }

    @Test fun guestLiveStopsWhenAccessEnds() {
        val g = invitedGuest(days = 1)
        val publishing = java.util.concurrent.atomic.AtomicBoolean(true)
        val feeder = Thread { var i = 0; while (publishing.get()) { hub.publish(byteArrayOf((i++).toByte()), 0); Thread.sleep(50) } }.apply { start() }
        try {
            val c = conn("/live", g).apply { connectTimeout = 2000; readTimeout = 3000 }
            val reader = MjpegReader(c.inputStream)
            assertNotNull(reader.nextFrame())
            val mine = open("/live"); val myReader = MjpegReader(mine.inputStream)
            assertNotNull(myReader.nextFrame())
            skewMs = 86_400_000L   // a day later
            val start = System.currentTimeMillis()
            while (reader.nextFrame() != null) {}
            assertTrue("stream ended after ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 1_000)
            assertNotNull(myReader.nextFrame())
            c.disconnect(); mine.disconnect()
        } finally { publishing.set(false); feeder.join() }
    }

    @Test fun removeAllGuestsStopsTheirViews() {
        val g = invitedGuest()
        val publishing = java.util.concurrent.atomic.AtomicBoolean(true)
        val feeder = Thread { var i = 0; while (publishing.get()) { hub.publish(byteArrayOf((i++).toByte()), 0); Thread.sleep(50) } }.apply { start() }
        try {
            val c = conn("/live", g).apply { connectTimeout = 2000; readTimeout = 3000 }
            val reader = MjpegReader(c.inputStream)
            assertNotNull(reader.nextFrame())
            val mine = open("/live"); val myReader = MjpegReader(mine.inputStream)
            assertNotNull(myReader.nextFrame())
            assertEquals(200, post("/viewers/remove-guests").code)
            val start = System.currentTimeMillis()
            while (reader.nextFrame() != null) {}
            assertTrue("stream ended after ${System.currentTimeMillis() - start} ms", System.currentTimeMillis() - start < 1_000)
            assertNotNull(myReader.nextFrame())
            c.disconnect(); mine.disconnect()
            val after = get("/status", auth = g)
            assertEquals(403, after.code); assertTrue(String(after.body).contains("bad key"))
        } finally { publishing.set(false); feeder.join() }
    }
}
