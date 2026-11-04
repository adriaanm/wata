import language.experimental.saferExceptions

class PhonePlaybackHttp(status: Int, body: String) extends HttpDo:
  def send(req: HttpRequest): HttpResponse = HttpResponse(status, body)

object PhonePlaybackTest:
  def client(status: Int): MatrixClient =
    Runtime.makeWithAudio(ClientConfig("http://test", "alice", "", 1000,
      Session("", "", "", "", "")), new PhonePlaybackHttp(status, "audio-data"), IosCaps.clock())

  def run(): Unit =
    downloadIdentity()
    receiptIdentity()
    try audioIdentity()
    catch case e: sgo.GoError => InterpTest.fail("tagged audio: " + e.message)

  def downloadIdentity(): Unit =
    val c = client(200)
    val hs = Hs(c.http, c.clock, c.cfg.homeserver, "")
    val keepRunning = Runtime.execPlayTagged(c, hs, ActPlayTagged("mxc://test/clip", "request-1"))
    c.audioCmds.tryReceive() match
      case a: Some[AudioCmd] => a.value match
        case p: AcPlayTagged =>
          InterpTest.check(p.token == "request-1" && p.ogg == Bytes.fromRawString("audio-data"),
            "download preserves tagged bytes and identity")
        case _ => InterpTest.fail("download lost tagged command")
      case None => InterpTest.fail("download did not enqueue audio")
    var i = 0
    while i < 16 do
      val queued = c.audioCmds.trySend(AcStopPlayback())
      i += 1
    val full = Runtime.execPlayTagged(c, hs, ActPlayTagged("mxc://test/clip", "full-queue"))
    checkFailure(c, "full-queue", false)
    val failed = client(404)
    val rejected = Runtime.execPlayTagged(failed,
      Hs(failed.http, failed.clock, failed.cfg.homeserver, ""), ActPlayTagged("mxc://test/missing", "missing"))
    checkFailure(failed, "missing", true)

  def checkFailure(c: MatrixClient, token: String, fetch: Boolean): Unit =
    Runtime.pollEvent(c) match
      case e: Some[UiEvent] => e.value match
        case p: EvPlaybackErrorTagged =>
          InterpTest.check(p.token == token && p.fetchFailed == fetch, "tagged failure identity/cause")
        case _ => InterpTest.fail("untagged download failure")
      case None => InterpTest.fail("missing tagged failure")

  def takePlay(c: MatrixClient): String = c.actions.tryReceive() match
    case a: Some[Action] => a.value match
      case p: ActPlayTagged => p.token
      case _ => "wrong-action"
    case None => ""

  def receiptIdentity(): Unit =
    PhonePlayback.reset()
    val c = client(200)
    val st = Pump.initial(IosCaps.clock())
    val first = PhonePlayback.request(st, c, "!one:test", "$one", "mxc://test/reused")
    val firstToken = takePlay(c)
    val waiting = PhonePlayback.request(first, c, "!two:test", "$two", "mxc://test/reused")
    InterpTest.check(takePlay(c) == "", "replacement waits for prior completion")
    val second = PhonePlayback.completed(waiting, c, firstToken, false, false)
    val secondToken = takePlay(c)
    InterpTest.check(firstToken != secondToken && second.wata.playingId == "$two", "replacement owns a fresh request")
    InterpTest.check(takePlay(c) == "", "cancellation emits no receipt")
    val stale = PhonePlayback.completed(second, c, "unknown", true, false)
    InterpTest.check(stale.wata.playingId == "$two" && takePlay(c) == "", "stale completion cannot mark or stop current message")
    val finished = PhonePlayback.completed(second, c, secondToken, true, false)
    InterpTest.check(!finished.wata.playing, "matching completion clears current playback")
    c.actions.tryReceive() match
      case a: Some[Action] => a.value match
        case receipt: ActReceipt =>
          InterpTest.check(receipt.roomId == "!two:test" && receipt.eventId == "$two", "receipt names completed request")
        case _ => InterpTest.fail("missing completed-message receipt")
      case None => InterpTest.fail("no completed-message receipt")
    PhonePlayback.reset()
    val older = PhonePlayback.request(st, c, "!one:test", "$old", "mxc://test/reused")
    val olderToken = takePlay(c)
    val interrupted = PhonePlayback.cancel(older)
    val newer = PhonePlayback.request(interrupted, c, "!two:test", "$new", "mxc://test/reused")
    val newerToken = takePlay(c)
    val oldFinished = PhonePlayback.completed(newer, c, olderToken, true, false)
    InterpTest.check(oldFinished.wata.playingId == "$new", "older completion preserves newer playback")
    c.actions.tryReceive() match
      case a: Some[Action] => a.value match
        case receipt: ActReceipt => InterpTest.check(receipt.eventId == "$old", "late receipt belongs to older request")
        case _ => InterpTest.fail("late completion produced wrong action")
      case None => InterpTest.fail("late completion lost its receipt")
    val quiet = PhonePlayback.cancel(oldFinished)
    val canceled = PhonePlayback.completed(quiet, c, newerToken, false, false)
    InterpTest.check(!canceled.wata.playing && takePlay(c) == "", "talk cancellation cannot receipt newer request")
    PhonePlayback.reset()

  def audioIdentity(): Unit throws sgo.GoError =
    go.audio.setupMixer()
    val encoder = go.audio.newEncoder()
    val pcm = go.audio.tone(440, 20 * 960)
    var packets: List[Bytes] = Nil
    var i = 0
    while i < 20 do
      packets = GoBytes.toPortable(encoder.encodeFrameAt(pcm, i)) :: packets
      i += 1
    encoder.close()
    val ogg = Ogg.writeStream(ListOps.reverse(packets))
    val cmds = sgo.makeChan[AudioCmd](16)
    val events = sgo.makeChan[AudioEvt](16)
    sgo.spawn(() => {
      val keepRunning = AudioThread.doPlayTagged(cmds, events, ogg, "decoded-request")
      ()
    })
    val clock = IosCaps.clock()
    val deadline = clock.nowUnixMillis() + 3000L
    var p = go.iosplayback.snapshot()
    while (!p.active || p.token != "decoded-request") && clock.nowUnixMillis() < deadline do
      clock.sleepMs(5L)
      p = go.iosplayback.snapshot()
    InterpTest.check(p.active && p.token == "decoded-request", "decoder forwards request to native player")
    val stopped = go.iosplayback.stop(p.generation)
    var event = events.tryReceive()
    while event.isEmpty && clock.nowUnixMillis() < deadline do
      clock.sleepMs(5L)
      event = events.tryReceive()
    event match
      case e: Some[AudioEvt] => e.value match
        case canceled: AePlaybackErrorTagged =>
          InterpTest.check(canceled.token == "decoded-request", "cancellation event retains request identity")
        case _ => InterpTest.fail("canceled audio emitted completion or lost identity")
      case None => InterpTest.fail("tagged audio never ended")
    println("native playback identities: checked")
