import language.experimental.saferExceptions

/** The LIVE ORACLE: integration-test scenarios run against a real
 *  wata-server, driven by `wata-fb integ <scenario> <baseUrl>`
 *  (tools/wataclient-integ.sh boots a FRESH server per scenario and reads
 *  the scoreboard).
 *
 *  AUDIO IS DECOUPLED: no audio thread exists in this driver; download-and-play
 *  surfaces `EvPlaybackError` since there's nothing to actually play through.
 *
 *  TOPOLOGY: rather than running both test users concurrently, this engine is
 *  a one-client-per-process singleton, so a scenario with two users
 *  (typically alice + bob) is broken into SEQUENTIAL PHASES —
 *  `phase(user)(driver)` = supervised { start; drive; stop }. Every assertion
 *  a concurrent test would make still holds (cross-client visibility flows
 *  through the server; a fresh server per scenario gives isolation); what
 *  changes is only WHEN the second client syncs (its initial sync picks up
 *  what the first client already did, instead of receiving a live push). The
 *  live long-poll path IS exercised wherever a phase waits for its OWN
 *  action's echo (send -> own-snapshot wait, receipt -> is_played
 *  round-trip, family send -> family wait).
 *
 *  CLOSURE RULE: a phase lambda may READ captured vals but must not ASSIGN
 *  enclosing vars (no captured-ref lowering for closures) — outputs cross
 *  phases through the `out*` module cells, set by defs. */
object Integ:

  // `val`-held Atomic[String] cells.
  private val baseC: sgo.Atomic[String] = sgo.atomic("")
  private def base: String = baseC.get()
  private val PASS = "testpass123"

  def run(args: Array[String]): Unit =
    if args.length < 3 then println("integ: want  wata-fb integ <scenario> <baseUrl>")
    else
      baseC.set(args(2))
      val name = args(1)
      var ok = false
      if name == "login-syncing" then ok = s01()
      else if name == "both-sync" then ok = s02()
      else if name == "voice-to-bob" then ok = s03()
      else if name == "receipt-accepted" then ok = s04()
      else if name == "receipt-roundtrip" then ok = s05()
      else if name == "multiturn-order" then ok = s06()
      else if name == "redaction" then ok = s07()
      else if name == "download-bytes" then ok = s08()
      else if name == "family-room" then ok = s09()
      else if name == "session-resume" then ok = s10()
      else if name == "dm-idempotent" then ok = s11()
      else if name == "dm-stock-create" then ok = s12()
      else if name == "backfill-paged" then ok = s13()
      else if name == "backfill-cap" then ok = s14()
      else if name == "offline-retry" then ok = s15()
      else if name == "auth-rejected" then ok = s16()
      else if name == "admin-rename" then ok = s17()
      else if name == "outbox-restart" then ok = s18()
      else if name == "client-handle" then ok = s19()
      else if name == "refused-then-provisioned" then ok = s20()
      else if name == "group-room" then ok = s21()
      else if name == "family-no-leave" then ok = s22()
      else if name == "wifi-cmd" then ok = s23()
      else if name == "receipt-both-played" then ok = s24()
      else println("integ: unknown scenario " + name)
      if ok then println("INTEG PASS " + name)
      else println("INTEG FAIL " + name)

  // ---- plumbing ---------------------------------------------------------------

  def cfg(user: String): ClientConfig =
    ClientConfig(base, user, PASS, 1000, Session("", "", "", "", ""))

  /** one client session as a supervised scope: start the loops, drive, wind
   *  down. The scope join is equivalent to joining the client's threads. */
  def phase(user: String)(body: MatrixClient => Boolean): Boolean =
    phaseCfg(cfg(user))(body)

  /** a phase whose client keeps its outbox on disk, in `dir` — two phases
   *  pointed at one directory are two clients over one queue, which is what a
   *  restart mid-outage is. */
  def phaseStored(config: ClientConfig, dir: String)(body: MatrixClient => Boolean): Boolean =
    val c = Runtime.makeStored(config, FbCaps.httpDo(), FbCaps.clock(), FbConfig.outboxAt(dir))
    try sgo.supervised {
      Runtime.start(c)
      var ok = body(c)
      Runtime.stopClient(c)
      ok
    }
    catch case e: Exception => scopeFailed(c, e)

  def phaseCfg(config: ClientConfig)(body: MatrixClient => Boolean): Boolean =
    val c = Runtime.make(config, FbCaps.httpDo(), FbCaps.clock())
    try sgo.supervised {
      Runtime.start(c)
      var ok = body(c)
      Runtime.stopClient(c)
      ok
    }
    catch case e: Exception => scopeFailed(c, e)

  /** A failed test scope is a failed scenario, never a successful default. */
  def scopeFailed(c: MatrixClient, e: Exception): Boolean =
    Runtime.stopClient(c)
    println("integ: scope failed: " + e.getMessage)
    false

  /** a fake Ogg payload ("OggS\x00\x02" + 8 zero bytes) — the media repo
   *  accepts arbitrary bytes; upload/send is what's exercised. */
  def fakeOgg(): Bytes =
    val bb = new BytesBuilder
    bb.addAscii("OggS")
    bb.addByte(0)
    bb.addByte(2)
    var i = 0
    while i < 8 do
      bb.addByte(0)
      i += 1
    bb.result()

  // ---- module out-cells (phase lambdas may not assign enclosing vars) ---------
  // `val`-held Atomic[String] cells.
  private val outIdC: sgo.Atomic[String] = sgo.atomic("")     // a user id
  private val outRoomC: sgo.Atomic[String] = sgo.atomic("")   // a room id
  private val outEventC: sgo.Atomic[String] = sgo.atomic("")  // an event id
  private val outMxcC: sgo.Atomic[String] = sgo.atomic("")    // an mxc url
  private val outEvent2C: sgo.Atomic[String] = sgo.atomic("") // a SECOND event id (s24)
  private def outId: String = outIdC.get()
  private def outRoom: String = outRoomC.get()
  private def outEvent: String = outEventC.get()
  private def outMxc: String = outMxcC.get()

  // ---- shared waits -------------------------------------------------------------

  def waitSyncing(c: MatrixClient): Boolean =
    Runtime.waitForConnection(c, Syncing(), 15000L)

  def waitSelf(c: MatrixClient): Boolean =
    Runtime.waitForSnapshot(c, s => s.hasSelfUser, 15000L)

  /** syncing + self snapshot; stashes the self user id in `outId`. */
  def grabSelf(c: MatrixClient): Boolean =
    if waitSyncing(c) && waitSelf(c) then
      outIdC.set(Runtime.lastSnap.selfUser.id)
      true
    else false

  /** enqueue a voice send and wait for its completion event. */
  def sendVoice(c: MatrixClient, roomId: String, contactId: String, durMs: Long): Boolean =
    Runtime.sendAction(c, ActSendVoice(roomId, contactId, fakeOgg(), durMs))
    waitSendResult(c, 20000L)

  def waitSendResult(c: MatrixClient, timeoutMs: Long): Boolean =
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var res = false
    var run = true
    while run do
      if c.clock.nowUnixMillis() >= deadline then run = false
      else
        // pollEvent returns Option (tryReceive) — no stash cell needed.
        Runtime.pollEvent(c) match
          case s: Some[UiEvent] =>
            val v = sendResultOf(s.value)
            if v == 1 then
              res = true
              run = false
            else if v == 2 then run = false
          case None => c.clock.sleepMs(20L)
    res

  def sendResultOf(e: UiEvent): Int = e match
    case _: EvSendComplete => 1
    case _: EvSendFailed   => 2
    case _                 => 0

  // ---- snapshot inspection (scenario assertion predicates) ---------------------

  def findConv(cs: List[Conversation], contactId: String): Option[Conversation] = cs match
    case h :: t => findConvStep(h, t, contactId)
    case Nil  => None

  def findConvStep(h: Conversation, t: List[Conversation], contactId: String): Option[Conversation] =
    if h.hasContact && h.contact.user.id == contactId then Some(h)
    else findConv(t, contactId)

  def findFamilyConv(cs: List[Conversation]): Option[Conversation] = cs match
    case h :: t => findFamilyStep(h, t)
    case Nil  => None

  def findFamilyStep(h: Conversation, t: List[Conversation]): Option[Conversation] =
    if isFamilyType(h.convType) then Some(h) else findFamilyConv(t)

  def isFamilyType(t: ConversationType): Boolean = t match
    case _: FamilyConv => true
    case _: GroupConv  => false
    case _: DmConv     => false

  def msgCount(ms: List[VoiceMessage]): Int =
    var n = 0
    var cur = ms
    var going = true
    while going do
      cur match
        case h :: t =>
          n += 1
          cur = t
        case Nil => going = false
    n

  def dropMsgs(ms: List[VoiceMessage], n: Int): List[VoiceMessage] =
    var cur = ms
    var i = 0
    while i < n do
      cur match
        case h :: t =>
          cur = t
          i += 1
        case Nil => i = n
    cur

  def dursMatch(ms: List[VoiceMessage], ds: List[Long]): Boolean =
    var cur = ms
    var want = ds
    var ok = true
    var going = true
    while going do
      want match
        case d :: dt => going = dursMatchStep(cur, d)
        case Nil   => going = false
      if going then
        want = tailDurs(want)
        cur = tailMsgs(cur)
      else ok = doneMatch(want)
    ok

  /** current message's duration equals `d`? false ends the walk (mismatch or
   *  ran out of messages). */
  def dursMatchStep(cur: List[VoiceMessage], d: Long): Boolean = cur match
    case m :: t => m.durationMs == d
    case Nil  => false

  def doneMatch(want: List[Long]): Boolean = want match
    case _ :: _ => false // walk ended early -> mismatch
    case Nil  => true

  def tailDurs(ds: List[Long]): List[Long] = ds match
    case _ :: t => t
    case Nil  => Nil

  def tailMsgs(ms: List[VoiceMessage]): List[VoiceMessage] = ms match
    case _ :: t => t
    case Nil  => Nil

  /** does the conversation with `contactId` have at least `min` messages? */
  def hasMsgFrom(s: StateSnapshot, contactId: String, min: Int): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => msgCount(cv.value.messages) >= min
      case None  => false

  /** the conversation's LAST k messages have exactly these durations, in
   *  order. */
  def lastDursMatch(s: StateSnapshot, contactId: String, ds: List[Long]): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => lastDursIn(cv.value.messages, ds)
      case None  => false

  /** `ds` is chronological — oldest first, the order the sender recorded them
   *  in — and the list is newest first, so the newest `k` are the list's HEAD
   *  read backwards. */
  def lastDursIn(ms: List[VoiceMessage], ds: List[Long]): Boolean =
    val k = lenDurs(ds)
    if msgCount(ms) < k then false
    else dursMatch(revMsgs(takeMsgs(ms, k)), ds)

  def takeMsgs(ms: List[VoiceMessage], n: Int): List[VoiceMessage] =
    var acc: List[VoiceMessage] = Nil
    var cur = ms
    var i = 0
    while i < n do
      cur match
        case h :: t =>
          acc = h :: acc
          cur = t
          i += 1
        case Nil => i = n
    revMsgs(acc)

  def revMsgs(ms: List[VoiceMessage]): List[VoiceMessage] =
    var acc: List[VoiceMessage] = Nil
    var cur = ms
    var going = true
    while going do
      cur match
        case h :: t =>
          acc = h :: acc
          cur = t
        case Nil => going = false
    acc

  def lenDurs(ds: List[Long]): Int =
    var n = 0
    var cur = ds
    var going = true
    while going do
      cur match
        case _ :: t =>
          n += 1
          cur = t
        case Nil => going = false
    n

  /** the message with `eventId` is marked played. */
  def msgPlayed(s: StateSnapshot, contactId: String, eventId: String): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => playedIn(cv.value.messages, eventId)
      case None  => false

  def playedIn(ms: List[VoiceMessage], eventId: String): Boolean = ms match
    case m :: t => playedStep(m, t, eventId)
    case Nil  => false

  def playedStep(m: VoiceMessage, t: List[VoiceMessage], eventId: String): Boolean =
    if m.id == eventId && m.isPlayed then true else playedIn(t, eventId)

  /** NO message with this duration remains (a missing conversation counts as
   *  gone). */
  def durGone(s: StateSnapshot, contactId: String, d: Long): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => !hasDurIn(cv.value.messages, d)
      case None  => true

  def hasDurIn(ms: List[VoiceMessage], d: Long): Boolean = ms match
    case m :: t => hasDurStep(m, t, d)
    case Nil  => false

  def hasDurStep(m: VoiceMessage, t: List[VoiceMessage], d: Long): Boolean =
    if m.durationMs == d then true else hasDurIn(t, d)

  /** family populated + a family-typed conversation. */
  def familyReady(s: StateSnapshot): Boolean =
    if !s.hasFamily then false
    else hasFamilyConv(s.conversations)

  def hasFamilyConv(cs: List[Conversation]): Boolean = findFamilyConv(cs) match
    case _: Some[Conversation] => true
    case None => false

  /** does the family conversation have a message with this duration? */
  def familyHasDur(s: StateSnapshot, d: Long): Boolean =
    if !s.hasFamily then false
    else familyDurIn(s.conversations, d)

  def familyDurIn(cs: List[Conversation], d: Long): Boolean = findFamilyConv(cs) match
    case cv: Some[Conversation] => hasDurIn(cv.value.messages, d)
    case None  => false

  /** stash the DM conversation's room id + LAST message's event id + mxc url. */
  def stashLastMsg(s: StateSnapshot, contactId: String): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => stashFromConv(cv.value)
      case None  => false

  /** the newest message is the HEAD, the list being newest first. */
  def stashFromConv(conv: Conversation): Boolean =
    stashMsgFields(conv.roomId, conv.messages)

  def stashMsgFields(roomId: String, lastOne: List[VoiceMessage]): Boolean = lastOne match
    case m :: t => stashMsg1(roomId, m)
    case Nil  => false

  def stashMsg1(roomId: String, m: VoiceMessage): Boolean =
    outRoomC.set(roomId)
    outEventC.set(m.id)
    outMxcC.set(m.mxcUrl)
    true

  /** stash the room id + event id + mxc of the message with duration `d`. */
  def stashMsgWithDur(s: StateSnapshot, contactId: String, d: Long): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => stashDurConv(cv.value, d)
      case None  => false

  def stashDurConv(conv: Conversation, d: Long): Boolean =
    stashDurWalk(conv.roomId, conv.messages, d)

  def stashDurWalk(roomId: String, ms: List[VoiceMessage], d: Long): Boolean = ms match
    case m :: t => stashDurStep(roomId, m, t, d)
    case Nil  => false

  def stashDurStep(roomId: String, m: VoiceMessage, t: List[VoiceMessage], d: Long): Boolean =
    if m.durationMs == d then stashMsg1(roomId, m)
    else stashDurWalk(roomId, t, d)

  /** stash the FAMILY conversation's room id. */
  def stashFamilyRoom(s: StateSnapshot): Boolean =
    findFamilyConv(s.conversations) match
      case cv: Some[Conversation] => stashRoomOf(cv.value)
      case None  => false

  def stashRoomOf(conv: Conversation): Boolean =
    outRoomC.set(conv.roomId)
    true

  // ---- direct-HTTP helpers (out-of-band Matrix HTTP calls, bypassing the
  // client runtime) --------------------------------------------------------------

  /** login outside any client runtime; "" on failure. */
  def directToken(user: String): String =
    val hs0 = Hs(FbCaps.httpDo(), FbCaps.clock(), base, "")
    val resp = MatrixHttp.login(hs0, user, PASS)
    if resp.status != 200 then ""
    else Matrix.parseLogin(MatrixHttp.parseOrNull(resp.body)).accessToken

  def directHs(token: String): Hs = Hs(FbCaps.httpDo(), FbCaps.clock(), base, token)

  // ============================ the scenarios ==================================

  /** login and reach syncing state. */
  def s01(): Boolean =
    phase("alice")(c => grabSelf(c))

  /** alice and bob both reach syncing (sequential phases — see header). */
  def s02(): Boolean =
    if !phase("alice")(c => grabSelf(c)) then false
    else phase("bob")(c => grabSelf(c))

  /** alice sends voice to bob, bob sees the message. */
  def s03(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => grabSelf(c) && sendVoice(c, "", bobId, 1000L)) then false
      else
        val aliceId = outId
        phase("bob")(c => grabSelf(c) &&
          Runtime.waitForSnapshot(c, s => hasMsgFrom(s, aliceId, 1), 20000L))

  /** bob acks alice's message with a read receipt (enqueue accepted). */
  def s04(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => grabSelf(c) && sendVoice(c, "", bobId, 1000L)) then false
      else
        val aliceId = outId
        phase("bob")(c => bobReceipts(c, aliceId))

  def bobReceipts(c: MatrixClient, aliceId: String): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => hasMsgFrom(s, aliceId, 1), 20000L) then false
    else if !stashLastMsg(Runtime.lastSnap, aliceId) then false
    else
      Runtime.sendAction(c, ActReceipt(outRoom, outEvent))
      true

  /** bob's own snapshot reflects the receipt he sent — the m.receipt
   *  round-trip over bob's own LIVE long-poll. */
  def s05(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => grabSelf(c) && sendVoice(c, "", bobId, 1000L)) then false
      else
        val aliceId = outId
        phase("bob")(c => bobReceiptRoundtrip(c, aliceId))

  def bobReceiptRoundtrip(c: MatrixClient, aliceId: String): Boolean =
    if !bobReceipts(c, aliceId) then false
    else
      val eid = outEvent
      Runtime.waitForSnapshot(c, s => msgPlayed(s, aliceId, eid), 20000L)

  /** multi-turn conversation preserves order and dedupes. */
  def s06(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => aliceSendsThree(c, bobId)) then false
      else
        val aliceId = outId
        if !phase("bob")(c => bobRepliesThree(c, aliceId)) then false
        else phase("alice")(c => grabSelf(c) &&
          Runtime.waitForSnapshot(c, s => lastDursMatch(s, bobId, durs6()), 30000L))

  def aliceSendsThree(c: MatrixClient, bobId: String): Boolean =
    if !grabSelf(c) then false
    else if !sendVoice(c, "", bobId, 100L) then false
    else if !sendVoice(c, "", bobId, 200L) then false
    else if !sendVoice(c, "", bobId, 300L) then false
    else Runtime.waitForSnapshot(c, s => lastDursMatch(s, bobId, durs3()), 30000L)

  def bobRepliesThree(c: MatrixClient, aliceId: String): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => lastDursMatch(s, aliceId, durs3()), 30000L) then false
    else if !stashLastMsg(Runtime.lastSnap, aliceId) then false
    else bobRepliesInto(c, aliceId, outRoom)

  /** bob replies into the SAME room (roomId set -> no DM resolution). */
  def bobRepliesInto(c: MatrixClient, aliceId: String, roomId: String): Boolean =
    if !sendVoice(c, roomId, aliceId, 400L) then false
    else if !sendVoice(c, roomId, aliceId, 500L) then false
    else if !sendVoice(c, roomId, aliceId, 600L) then false
    else Runtime.waitForSnapshot(c, s => lastDursMatch(s, aliceId, durs6()), 30000L)

  def durs3(): List[Long] =
    var ds: List[Long] = Nil
    ds = 300L :: ds
    ds = 200L :: ds
    ds = 100L :: ds
    ds

  def durs6(): List[Long] =
    var ds: List[Long] = Nil
    ds = 600L :: ds
    ds = 500L :: ds
    ds = 400L :: ds
    ds = 300L :: ds
    ds = 200L :: ds
    ds = 100L :: ds
    ds

  /** alice deletes (redacts) a message and bob sees the redaction. Marker
   *  777; bob must see it BEFORE the redaction. */
  def s07(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => aliceSendsMarker(c, bobId, 777L)) then false
      else
        val aliceId = outId
        if !phase("bob")(c => grabSelf(c) &&
            Runtime.waitForSnapshot(c, s => lastDursMatch(s, aliceId, one(777L)), 20000L)) then false
        else
          val room = outRoom
          val event = outEvent
          if !phase("alice")(c => aliceRedacts(c, room, event)) then false
          else phase("bob")(c => grabSelf(c) &&
            Runtime.waitForSnapshot(c, s => durGone(s, aliceId, 777L), 20000L))

  /** send a marker to `contactId`, wait for it in the OWN snapshot, stash its
   *  room/event/mxc. */
  def aliceSendsMarker(c: MatrixClient, contactId: String, d: Long): Boolean =
    if !grabSelf(c) then false
    else if !sendVoice(c, "", contactId, d) then false
    else if !Runtime.waitForSnapshot(c, s => lastDursMatch(s, contactId, one(d)), 20000L) then false
    else stashMsgWithDur(Runtime.lastSnap, contactId, d)

  def aliceRedacts(c: MatrixClient, roomId: String, eventId: String): Boolean =
    if !grabSelf(c) then false
    else
      // FIFO: the redact executes before the ActQuit pill ends the phase.
      Runtime.sendAction(c, ActRedact(roomId, eventId))
      true

  def one(d: Long): List[Long] =
    var ds: List[Long] = Nil
    ds = d :: ds
    ds

  /** bob downloads alice's audio and bytes match — direct HTTP as bob,
   *  outside the client runtime (the audio queue is stubbed). */
  def s08(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => aliceSendsMarker(c, bobId, 555L)) then false
      else
        val aliceId = outId
        if !phase("bob")(c => grabSelf(c) &&
            Runtime.waitForSnapshot(c, s => lastDursMatch(s, aliceId, one(555L)), 20000L) &&
            stashMsgWithDur(Runtime.lastSnap, aliceId, 555L)) then false
        else downloadMatches(outMxc)

  def downloadMatches(mxc: String): Boolean =
    val tok = directToken("bob")
    if tok == "" then false
    else
      val dl = MatrixHttp.downloadMedia(directHs(tok), mxc)
      dl.status == 200 && Bytes.fromRawString(dl.body) == fakeOgg()

  /** family room — SERVER-MINTED (plan 0018): nobody creates anything.
   *  Both accounts are joined to the stamped room from boot, so alice's very
   *  first snapshot already carries the family conversation; she sends
   *  marker 888 into it and bob sees it. */
  def s09(): Boolean =
    if !phase("alice")(c => aliceFamilySend(c, 888L)) then false
    else phase("bob")(c => grabSelf(c) &&
      Runtime.waitForSnapshot(c, s => familyReady(s), 30000L) &&
      Runtime.waitForSnapshot(c, s => familyHasDur(s, 888L), 20000L))

  def aliceFamilySend(c: MatrixClient, d: Long): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => familyReady(s), 30000L) then false
    else if !stashFamilyRoom(Runtime.lastSnap) then false
    else if !sendVoice(c, outRoom, "", d) then false
    else Runtime.waitForSnapshot(c, s => familyHasDur(s, d), 20000L)

  /** login-or-resume via a stored session (not part of the original nine
   *  scenarios above): resume with a stored token — the second client
   *  carries a WRONG password, so only the resume path can reach Syncing;
   *  the published creds must be the STORED token (no fresh login). */
  def s10(): Boolean =
    if !phase("alice")(c => grabSelf(c)) then false
    else
      val creds = Runtime.lastAuth
      if creds.accessToken == "" then false
      else
        val stored = Session(base, "alice", creds.accessToken, creds.userId, "dev0")
        val config = ClientConfig(base, "alice", "WRONG-PASSWORD", 1000, stored)
        if !phaseCfg(config)(c => grabSelf(c)) then false
        else Runtime.lastAuth.accessToken == creds.accessToken

  // ---- canonical DMs -----------------------------------------------------------

  /** BOTH sides resolve the DM, each unaware of the other, and converge on ONE
   *  room — the property the old client's dedup/convergence dance existed to
   *  approximate. Asking twice from the same side is the same answer again, and
   *  the room the client actually sends into is that same room. */
  def s11(): Boolean =
    val atok = directToken("alice")
    val btok = directToken("bob")
    if atok == "" || btok == "" then false
    else
      val a1 = dmRoomId(atok, "@bob:localhost")
      val b1 = dmRoomId(btok, "@alice:localhost")
      val a2 = dmRoomId(atok, "bob")
      if a1 == "" then false
      else if a1 != b1 then false
      else if a1 != a2 then false
      else aliceSendsInto(a1)

  /** alice's first send resolves the DM through the endpoint (roomId "") and
   *  lands in exactly the room both sides already agreed on. */
  def aliceSendsInto(want: String): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => aliceSendsMarker(c, bobId, 111L)) then false
      else outRoom == want

  /** a stock Matrix client's DM-shaped createRoom is answered with the SAME
   *  canonical room — twice over, and from the other side too, so no duplicate
   *  DM can appear even from a client that never heard of the endpoint. */
  def s12(): Boolean =
    val atok = directToken("alice")
    val btok = directToken("bob")
    if atok == "" || btok == "" then false
    else
      val canonical = dmRoomId(atok, "@bob:localhost")
      val c1 = stockDmRoomId(atok, "@bob:localhost")
      val c2 = stockDmRoomId(atok, "@bob:localhost")
      val c3 = stockDmRoomId(btok, "@alice:localhost")
      if canonical == "" then false
      else canonical == c1 && canonical == c2 && canonical == c3

  // ---- limited-timeline backfill (the paged /messages walk + queue drain) ------
  //
  // Both scenarios force a DEEP GAP while alice's client is away: the DM room
  // is minted out-of-band (the dm endpoint joins both sides), bob pumps voice
  // events into it by direct HTTP, and only THEN does alice's client start.
  // Her initial sync's room block carries the newest `timelineWindow` (20)
  // events with `limited: true`, so everything older arrives only through the
  // deferred GET /messages walk (50-event pages, 2 per round, 10-page cap).
  // The pump gives message i duration i, so ONE walk of the final snapshot
  // (`dursRun`) asserts completeness, exact count, and chronological order at
  // once — and the counts are chosen against the server's window (20) and the
  // client's page size (50) so that the assertion can only pass if the paged
  // walk really ran.

  /** alice syncs into a room holding 130 pumped messages: 20 arrive in the
   *  limited window, the other 110 need THREE backward /messages pages (50 >
   *  110/3 > 2×50 − 110), so a single-page backfill cannot satisfy the exact
   *  1..130 run. */
  def s13(): Boolean =
    val atok = directToken("alice")
    val btok = directToken("bob")
    if atok == "" || btok == "" then false
    else
      val room = dmRoomId(atok, "@bob:localhost")
      // the dm endpoint joins only its CALLER (the peer holds an invite), so
      // bob asks too before pumping — and must get the same canonical room.
      if room == "" || dmRoomId(btok, "@alice:localhost") != room then false
      else if !pumpVoices(btok, room, 130) then false
      else phase("alice")(c => grabSelf(c) &&
        Runtime.waitForSnapshot(c, s => dursRun(s, "@bob:localhost", 1L, 130), 30000L))

  /** a gap deeper than the 10-page cap STAYS a gap: 531 pumped messages =
   *  20 in the window + 10 pages × 50 recovered = exactly 520 present,
   *  starting at duration 12 (messages 1..11 are the abandoned deep end),
   *  and the count never grows past 520 afterwards. */
  def s14(): Boolean =
    val atok = directToken("alice")
    val btok = directToken("bob")
    if atok == "" || btok == "" then false
    else
      val room = dmRoomId(atok, "@bob:localhost")
      if room == "" || dmRoomId(btok, "@alice:localhost") != room then false
      else if !pumpVoices(btok, room, 531) then false
      else phase("alice")(c => capChecks(c))

  def capChecks(c: MatrixClient): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => dursRun(s, "@bob:localhost", 12L, 520), 60000L) then false
    // no later snapshot may exceed the cap's yield — the walk must NOT resume.
    else if Runtime.waitForSnapshot(c, s => hasMsgFrom(s, "@bob:localhost", 521), 2500L) then false
    else true

  // ---- the connect lifecycle off the happy path (plan 0022) ------------------

  /** a base URL nothing is listening on: port 1 on loopback refuses
   *  immediately, which is the "server is down" case without a second
   *  harness. */
  val DEAD_BASE = "http://127.0.0.1:1"

  /** SERVER DOWN: the client keeps trying (login attempts accumulate — the old
   *  runtime made exactly one and stood down), the failure is reported as
   *  `ConnError`, a retry poke shortens the wait, the action queue absorbs far
   *  more actions than it holds WITHOUT ever blocking the caller (a blocking
   *  send here would hang the scenario until the harness timeout), and the
   *  double teardown is a no-op rather than a panic. */
  def s15(): Boolean =
    val config = ClientConfig(DEAD_BASE, "alice", PASS, 1000, Session("", "", "", "", ""))
    val c = Runtime.make(config, FbCaps.httpDo(), FbCaps.clock())
    try sgo.supervised {
      Runtime.start(c)
      val ok = offlineChecks(c)
      Runtime.stopClient(c)
      Runtime.stopClient(c)   // idempotent: Settings->Network OFF, then quit
      ok
    }
    catch case e: Exception => scopeFailed(c, e)

  def offlineChecks(c: MatrixClient): Boolean =
    if !Runtime.waitForConnection(c, ConnError(), 10000L) then false
    else if !spamActions(c, 500) then false
    else
      // the poke lands inside a backoff slice, so a second attempt follows
      // within a second rather than at the end of the current ceiling
      val before = Runtime.loginAttempts
      Runtime.retryNow(c)
      waitLogins(c, before + 1, 5000L)

  /** enqueue far more actions than the queue holds. Every one of these calls
   *  is a `trySend`, so the whole burst returns immediately; the dropped ones
   *  surface as failure events (which nothing here has to consume). */
  def spamActions(c: MatrixClient, n: Int): Boolean =
    var i = 0
    while i < n do
      Runtime.sendAction(c, ActReceipt("!room:localhost", "$evt"))
      i += 1
    true

  def waitLogins(c: MatrixClient, want: Int, timeoutMs: Long): Boolean =
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var ok = false
    var run = true
    while run do
      if Runtime.loginAttempts >= want then
        ok = true
        run = false
      else if c.clock.nowUnixMillis() >= deadline then run = false
      else c.clock.sleepMs(20L)
    ok

  /** WRONG PASSWORD: a live server that refuses the credentials publishes
   *  `ConnAuthRejected`, not the generic error — and the loop stays alive, so
   *  a poke still produces another attempt (the ceiling sleep is
   *  interruptible). */
  def s16(): Boolean =
    val config = ClientConfig(base, "alice", "not-the-password", 1000, Session("", "", "", "", ""))
    val c = Runtime.make(config, FbCaps.httpDo(), FbCaps.clock())
    try sgo.supervised {
      Runtime.start(c)
      val ok = rejectedChecks(c)
      Runtime.stopClient(c)
      ok
    }
    catch case e: Exception => scopeFailed(c, e)

  def rejectedChecks(c: MatrixClient): Boolean =
    if !Runtime.waitForConnection(c, ConnAuthRejected(), 10000L) then false
    else
      val before = Runtime.loginAttempts
      Runtime.retryNow(c)
      waitLogins(c, before + 1, 5000L)

  // ---- the admin rename reaches a LIVE client -----------------------------------

  /** An admin renames someone while a client is syncing, and that client sees
   *  the new name with no restart (plan 0021's names ruling: display names are
   *  the account's, set through the admin interface — so the propagation path
   *  has to be the running one).
   *
   *  The path under test is the server's profile fan-out: `setDisplayName`
   *  rewrites the user's `m.room.member` event in every joined room, and that
   *  state event rides the observer's next incremental sync. alice is the
   *  built-in admin here (no `WATA_USERS` — harness mode), and she is also the
   *  observer; bob is renamed.
   *
   *  Bob's phase runs first and only to auto-join the DM his side: the
   *  fan-out rewrites JOINED memberships only (an invite still carries the
   *  name it was sent with, as in Matrix at large), so an invite-only member
   *  would prove nothing. */
  def s17(): Boolean =
    val atok = directToken("alice")
    if atok == "" then false
    else if dmRoomId(atok, "@bob:localhost") == "" then false
    else if !phase("bob")(c => grabSelf(c) &&
      Runtime.waitForSnapshot(c, s => contactNamed(s, "@alice:localhost", "Alice"), 20000L)) then false
    else phase("alice")(c => renameSeen(c, atok))

  def renameSeen(c: MatrixClient, atok: String): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => contactNamed(s, "@bob:localhost", "Bob"), 20000L) then false
    else if !adminRename(atok, "bob", "Bobby") then false
    else Runtime.waitForSnapshot(c, s => contactNamed(s, "@bob:localhost", "Bobby"), 20000L)

  /** POST /_wata/v1/admin/users/{user}/displayname as an admin. */
  def adminRename(token: String, user: String, name: String): Boolean =
    val resp = MatrixHttp.request(directHs(token), "POST",
      "/_wata/v1/admin/users/" + user + "/displayname",
      "application/json", "{\"displayname\":\"" + name + "\"}")
    resp.status == 200

  def contactNamed(s: StateSnapshot, userId: String, name: String): Boolean =
    nameOfContact(s.contacts, userId) == name

  def nameOfContact(cs: List[Contact], userId: String): String = cs match
    case h :: t => nameOfContactStep(h, t, userId)
    case Nil  => ""

  def nameOfContactStep(h: Contact, t: List[Contact], userId: String): String =
    if h.user.id == userId then h.user.displayName else nameOfContact(t, userId)

  /** pump `n` voice events by direct HTTP (each ~1ms on loopback — a client
   *  phase would long-poll between sends). Message i gets duration i; the mxc
   *  is a shared fake (nothing downloads it here). */
  def pumpVoices(token: String, roomId: String, n: Int): Boolean =
    val hs = directHs(token)
    var i = 1
    var ok = true
    while ok && i <= n do
      val resp = MatrixHttp.sendVoiceMessage(hs, roomId, "mxc://localhost/pumped", i.toLong, 12, i)
      ok = resp.status == 200
      i += 1
    ok

  /** the conversation with `contactId` holds EXACTLY `n` messages with
   *  durations `firstDur, firstDur+1, …` in order — completeness, count, and
   *  chronological order in one walk. */
  def dursRun(s: StateSnapshot, contactId: String, firstDur: Long, n: Int): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => runMatches(cv.value.messages, firstDur, n)
      case None => false

  /** Walked from the head, which is the NEWEST message, so the run counts
   *  DOWN from the last duration to `firstDur`. The caller still names the
   *  run chronologically — that is how the sender produced it. */
  def runMatches(ms: List[VoiceMessage], firstDur: Long, n: Int): Boolean =
    var cur = ms
    var want = firstDur + n.toLong - 1L
    var left = n
    var ok = true
    var going = true
    while going do
      cur match
        case m :: t =>
          if left == 0 then
            ok = false
            going = false
          else if m.durationMs != want then
            ok = false
            going = false
          else
            want -= 1L
            left -= 1
            cur = t
        case Nil =>
          if left != 0 then ok = false
          going = false
    ok

  /** the dialect endpoint, out of band; "" on failure. */
  def dmRoomId(token: String, peer: String): String =
    val resp = MatrixHttp.dmRoom(directHs(token), peer)
    if resp.status != 200 then "" else MatrixHttp.parseRoomId(resp.body)

  /** what a stock client sends: createRoom with is_direct + one invitee. */
  def stockDmRoomId(token: String, peer: String): String =
    val resp = MatrixHttp.createRoomStockDm(directHs(token), peer)
    if resp.status != 200 then "" else MatrixHttp.parseRoomId(resp.body)

  // ---- the outbox: sends survive an outage and a restart (plan 0022) ---------

  /** A message recorded while the server is unreachable is QUEUED, persisted,
   *  and delivered by a LATER client — in the order it was spoken — as soon as
   *  a sync round proves the server reachable. Three entries go in against a
   *  dead base:
   *
   *    1. one addressed to a room alice is not in — the POISONED head. On
   *       recovery the server answers 404, which is the UNDELIVERABLE class:
   *       it is dropped (loudly — the conversation is marked) and the queue
   *       KEEPS GOING rather than retrying it forever behind everything else.
   *    2, 3. two for bob's DM, which does not exist yet — queued against the
   *       CONTACT id, so the retry has to resolve the DM room itself.
   *
   *  The second phase is a different client over the SAME outbox directory,
   *  which is what a restart mid-outage is: nothing but the directory carries
   *  between them. */
  def s18(): Boolean =
    val dir = tmpDir() + "/wata-outbox-integ-" + FbCaps.clock().nowUnixMillis()
    if !phaseStored(downCfg(), dir)(c => queueWhileDown(c)) then false
    else if !phaseStored(cfg("alice"), dir)(c => outboxDrains(c)) then false
    else phaseStored(downCfg(), capDir())(c => queueOverflows(c))

  def downCfg(): ClientConfig =
    ClientConfig(DEAD_BASE, "alice", PASS, 1000, Session("", "", "", "", ""))

  def capDir(): String = tmpDir() + "/wata-outbox-cap-" + FbCaps.clock().nowUnixMillis()

  /** the harness runs hermetically; `TMPDIR` is where a mac puts one. */
  def tmpDir(): String =
    var d = go.sys.getenv("TMPDIR")
    if d == "" then d = "/tmp"
    d

  /** three failed sends -> three queue entries, and each one on disk. */
  def queueWhileDown(c: MatrixClient): Boolean =
    if !Runtime.waitForConnection(c, ConnError(), 10000L) then false
    else
      Runtime.sendAction(c, ActSendVoice("!nope:localhost", "", fakeOgg(), 400L))
      if waitSendResult(c, 20000L) then false            // it must FAIL, not send
      else
        Runtime.sendAction(c, ActSendVoice("", "@bob:localhost", fakeOgg(), 500L))
        if waitSendResult(c, 20000L) then false
        else
          Runtime.sendAction(c, ActSendVoice("", "@bob:localhost", fakeOgg(), 600L))
          if waitSendResult(c, 20000L) then false
          else waitPending(c, 3, 5000L) && persistedOnDisk(c, 3)

  /** the entries are readable back out of the store itself — the queue is on
   *  disk, not merely in the process that made it. */
  def persistedOnDisk(c: MatrixClient, want: Int): Boolean =
    var n = 0
    // direct cross-module val read: the standing proof of the
    // CROSS-MODULE-VAL-READ fix (pin f0bce9e).
    val cap = Outbox.CAP
    var i = 0
    while i < cap do
      if c.outbox.read(i) != "" then n = n + 1
      i = i + 1
    n == want

  def waitPending(c: MatrixClient, want: Int, timeoutMs: Long): Boolean =
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var ok = false
    var run = true
    while run do
      if Outbox.pending() == want then
        ok = true
        run = false
      else if c.clock.nowUnixMillis() >= deadline then run = false
      else c.clock.sleepMs(20L)
    ok

  /** the restarted client: the queue came back from disk, the poisoned head is
   *  dropped with its conversation marked, and the two real messages land in
   *  bob's DM in the order they were spoken. */
  def outboxDrains(c: MatrixClient): Boolean =
    if Outbox.pending() != 3 then false
    else if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c,
      s => lastDursMatch(s, "@bob:localhost", 500L :: 600L :: Nil), 30000L) then false
    else if !waitPending(c, 0, 20000L) then false
    else hasDropped("!nope:localhost")

  /** THE CAP: the queue holds `Outbox.CAP` messages and no more. Past it the
   *  OLDEST is dropped — data loss, so it is marked exactly like a message the
   *  server refused. */
  def queueOverflows(c: MatrixClient): Boolean =
    if !Runtime.waitForConnection(c, ConnError(), 10000L) then false
    else
      spamSends(c, Outbox.CAP + 4)
      waitPending(c, Outbox.CAP, 30000L) && hasDropped("@bob:localhost")

  def spamSends(c: MatrixClient, n: Int): Unit =
    var i = 0
    while i < n do
      Runtime.sendAction(c, ActSendVoice("", "@bob:localhost", fakeOgg(), 100L))
      val done = waitSendResult(c, 20000L)
      i += 1

  def hasDropped(key: String): Boolean = keyIn(Outbox.droppedKeys(), key)

  // ---- the client handle: a shell that owns its own loop (plan 0025) ---------

  /** THE HANDLE, end to end. Every other scenario runs the client the way
   *  `wata-fb` does — inside a `supervised` scope the driver never leaves. This
   *  one runs it the way a phone shell has to: `ClientHandle.start` returns
   *  immediately, the client lives on its own goroutine, and the driver
   *  observes it from outside through pushed dirty flags.
   *
   *    1. start -> `EvConnDirty` arrives and `connection()` reads live.
   *    2. bob sends a voice message OUT OF BAND (a direct HTTP send with his
   *       own token — no second client runtime): `EvSnapshotDirty` arrives and
   *       `snapshot()` shows the message.
   *    3. DROP SOUNDNESS: the driver sleeps through several sync rounds
   *       without draining, so the bounded topic queue overflows and events are
   *       dropped. The snapshot it then reads is still the true one, and a
   *       SECOND out-of-band message still pushes an event — a full queue is a
   *       missed notification, never a missed state or a wedged pump.
   *    4. stop + join: the goroutine really exits, proved by starting a SECOND
   *       handle in the same process (the runtime's module cells are the
   *       engine's — a leaked goroutine would still be writing them). */
  def s19(): Boolean =
    val btok = directToken("bob")
    if btok == "" then false
    else
      val h = ClientHandle.start(cfg("alice"), FbCaps.httpDo(), FbCaps.clock())
      val ok = handleSession(h, btok)
      val gone = ClientHandle.stopAndJoin(h, 20000L)
      if !(ok && gone) then false
      else
        // the restart: nothing of the first client is left running
        val h2 = ClientHandle.start(cfg("alice"), FbCaps.httpDo(), FbCaps.clock())
        val live = waitLive(h2, 20000L)
        val gone2 = ClientHandle.stopAndJoin(h2, 20000L)
        live && gone2

  def handleSession(h: Handle, btok: String): Boolean =
    if !waitLive(h, 20000L) then false
    else if !sendFromBob(btok, 910L, 1) then false
    else if !waitSnapshotTopic(h, (s: StateSnapshot) =>
      lastDursMatch(s, "@bob:localhost", 910L :: Nil), 30000L) then false
    else dropSoundness(h, btok)

  /** the conn topic that reports a LIVE client: the flag says "read the state",
   *  and the state is what is asserted. */
  def waitLive(h: Handle, timeoutMs: Long): Boolean =
    val deadline = FbCaps.clock().nowUnixMillis() + timeoutMs
    var ok = false
    var run = true
    while run do
      if connLive(h.connection()) then
        ok = true
        run = false
      else if FbCaps.clock().nowUnixMillis() >= deadline then run = false
      else drop1(h.waitEvent(200L))
    ok

  def connLive(s: ConnectionState): Boolean = s match
    case _: Connected => true
    case _: Syncing   => true
    case _            => false

  /** wait for a snapshot topic whose snapshot satisfies `pred`. Other topics
   *  are read and discarded — they are flags, and the state is the answer. */
  def waitSnapshotTopic(h: Handle, pred: StateSnapshot => Boolean, timeoutMs: Long): Boolean =
    val deadline = FbCaps.clock().nowUnixMillis() + timeoutMs
    var ok = false
    var run = true
    while run do
      if FbCaps.clock().nowUnixMillis() >= deadline then run = false
      else
        h.waitEvent(500L) match
          case e: Some[Event] =>
            if isSnapshotTopic(e.value) && pred(h.snapshot()) then
              ok = true
              run = false
          case None => ()
    ok

  def isSnapshotTopic(e: Event): Boolean = e match
    case _: EvSnapshotDirty => true
    case _                  => false

  def drop1(o: Option[Event]): Unit = ()

  /** bob speaks without a client: upload + send over his own token, the same
   *  request pair a live client makes. `txn` must DIFFER per send — a Matrix
   *  transaction id is per-access-token, so a repeated one is treated as a
   *  retry of the first message and the second never appears. */
  def sendFromBob(btok: String, durMs: Long, txn: Int): Boolean =
    Outbox.sendOnce(directHs(btok), "", "@alice:localhost", fakeOgg(), durMs, txn) ==
      Outbox.DELIVERED

  /** sleep through several rounds with nobody draining — the 16-slot topic
   *  queue fills and the runtime's `trySend`s start failing, which is the
   *  designed behavior — then check that nothing was actually lost: the
   *  snapshot is current, and the pump still delivers the next change. */
  def dropSoundness(h: Handle, btok: String): Boolean =
    FbCaps.clock().sleepMs(6000L)
    if !lastDursMatch(h.snapshot(), "@bob:localhost", 910L :: Nil) then false
    else if !sendFromBob(btok, 920L, 2) then false
    else waitSnapshotTopic(h, (s: StateSnapshot) =>
      lastDursMatch(s, "@bob:localhost", 910L :: 920L :: Nil), 30000L)

  def keyIn(xs: List[String], k: String): Boolean = xs match
    case h :: t => if h == k then true else keyIn(t, k)
    case Nil    => false

  // ---- the enrolment redial + device provisioning (plans 0014 + 0027) --------

  /** REFUSED, THEN PROVISIONED, IN ONE PROCESS — the whole zero-manual-steps
   *  arc. The client carries NO credentials at all: the iroh transport
   *  refuses its node id, the driver says so on stdout, and the harness —
   *  tools/tunnel-smoke.py's enrolment leg — approves the node WITH AN
   *  ACCOUNT while this very process keeps running. The SAME client object
   *  then has to redial its way in on its ordinary retry cadence AND turn
   *  the admitted connection into a session through device-login (there is
   *  no password to fall back on), reaching Syncing with a self user — an
   *  authenticated sync, the acceptance call of plan 0027.
   *
   *  `WATA_EXPECT_USER`, when the harness sets it, pins WHOSE session came
   *  back: the token must belong to the account bound at approve, not to
   *  anything the client named (it named nothing).
   *
   *  It also pins the UI half: `Enrol.refused()` — what puts the QR screen
   *  on the boot frame — must read false again once the link is up, and the
   *  admitted-but-unauthenticated window must read as `Enrol.provisioning()`
   *  (the boot screen's "setting up..." arc), still true after the session
   *  since only `everLive` retires the boot screen. */
  def s20(): Boolean =
    phaseCfg(ClientConfig(base, "", "", 1000, Session("", "", "", "", "")))(c =>
      admittedAfterRefusal(c))

  def admittedAfterRefusal(c: MatrixClient): Boolean =
    if !waitRefused(c, 30000L) then
      println("integ: the transport was never refused — there is nothing to redial after")
      false
    else
      println("INTEG REFUSED")     // the harness approves this node on this line
      if !waitAdmitted(c, admitTimeoutMs()) then
        println("integ: the approved node never got a session — the refusal latched, or device-login answered nothing")
        false
      else if !Runtime.waitForSnapshot(c, s => s.hasSelfUser, 20000L) then false
      else if !expectedSelf() then
        println("integ: the session belongs to " + Runtime.lastSnap.selfUser.id +
          ", not the bound account " + go.sys.getenv("WATA_EXPECT_USER"))
        false
      else if Enrol.refused() then
        println("integ: the refusal survived a live session — the QR screen would stay up")
        false
      else if !Enrol.provisioning() then
        println("integ: the provisioning arc never latched — the boot screen would say 'waiting for network' over an approval")
        false
      else true

  /** how long the client keeps redialing after INTEG REFUSED before giving
   *  up (default 90s — the prompt-approval smoke). WATA_INTEG_ADMIT_TIMEOUT_MS
   *  raises it so an aged-refusal harness can hold the approval back for
   *  minutes of wall clock while this process sits refused, then approve. */
  def admitTimeoutMs(): Long =
    FbCaps.parseMs(go.sys.getenv("WATA_INTEG_ADMIT_TIMEOUT_MS"), 90000L)

  /** the harness's pin on WHOSE session device-login answered; unset = any. */
  def expectedSelf(): Boolean =
    val want = go.sys.getenv("WATA_EXPECT_USER")
    want == "" || Runtime.lastSnap.selfUser.id == want

  /** wait for a live session while POKING the retry between slices — what the
   *  boot screen's OK key does, and what a device with several loops of its own
   *  produces anyway: dials that keep coming faster than any backoff.
   *
   *  That is the sharp end of the bug this pins. The transport answers a dial
   *  from its cached refused connection for a cooldown before it will attempt
   *  another handshake; while the cooldown was re-stamped on every one of those
   *  fast local failures, a device that kept trying slid the window forward
   *  forever and NEVER attempted one — trying harder was what kept it out. So a
   *  poke must make admission sooner, never impossible. */
  def waitAdmitted(c: MatrixClient, timeoutMs: Long): Boolean =
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var ok = false
    var run = true
    while run do
      if Runtime.waitForConnection(c, Syncing(), 1000L) then
        ok = true
        run = false
      else if c.clock.nowUnixMillis() >= deadline then run = false
      else Runtime.retryNow(c)
    ok

  // ---- canonical family + groups (plan 0018) ---------------------------------

  /** GROUPS, end to end. alice mints "kids" with bob through the dialect
   *  endpoint (a re-POST is the same room — the get-or-extend key is the
   *  stamp's name), then her client shows a GROUP conversation named by the
   *  stamp; she sends marker 999 into it and bob's client — joined
   *  server-side, no invite, no accept — sees the group AND the message. */
  def s21(): Boolean =
    val atok = directToken("alice")
    if atok == "" then false
    else
      val g1 = groupRoomId(atok, "{\"name\":\"kids\",\"members\":[\"bob\"]}")
      val g2 = groupRoomId(atok, "{\"name\":\"kids\"}")
      if g1 == "" || g1 != g2 then false
      else if groupRoomId(atok, "{\"name\":\"kids\",\"members\":[\"nobody\"]}") != "" then false
      else
        val want = g1
        if !phase("alice")(c => aliceGroupSend(c, want, 999L)) then false
        else phase("bob")(c => grabSelf(c) &&
          Runtime.waitForSnapshot(c, s => groupConvIs(s, "kids", want), 30000L) &&
          Runtime.waitForSnapshot(c, s => groupHasDur(s, "kids", 999L), 20000L))

  def aliceGroupSend(c: MatrixClient, roomId: String, d: Long): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => groupConvIs(s, "kids", roomId), 30000L) then false
    else if !sendVoice(c, roomId, "", d) then false
    else Runtime.waitForSnapshot(c, s => groupHasDur(s, "kids", d), 20000L)

  /** the group conversation named `name` exists and is the expected room. */
  def groupConvIs(s: StateSnapshot, name: String, roomId: String): Boolean =
    findGroupConv(s.conversations, name) match
      case cv: Some[Conversation] => cv.value.roomId == roomId
      case None => false

  def groupHasDur(s: StateSnapshot, name: String, d: Long): Boolean =
    findGroupConv(s.conversations, name) match
      case cv: Some[Conversation] => hasDurIn(cv.value.messages, d)
      case None => false

  def findGroupConv(cs: List[Conversation], name: String): Option[Conversation] = cs match
    case h :: t => findGroupStep(h, t, name)
    case Nil  => None

  def findGroupStep(h: Conversation, t: List[Conversation], name: String): Option[Conversation] =
    if isGroupType(h.convType) && h.name == name then Some(h) else findGroupConv(t, name)

  def isGroupType(t: ConversationType): Boolean = t match
    case _: GroupConv  => true
    case _: FamilyConv => false
    case _: DmConv     => false

  /** `POST /_wata/v1/group` out of band; "" on any non-200. */
  def groupRoomId(token: String, body: String): String =
    val resp = MatrixHttp.request(directHs(token), "POST", "/_wata/v1/group",
      "application/json", body)
    if resp.status != 200 then "" else MatrixHttp.parseRoomId(resp.body)

  /** NO-LEAVE: the family room refuses `POST /rooms/{id}/leave` with 403 —
   *  the account list is the roster. An ordinary room still leaves fine (the
   *  guard is the family stamp, not the verb). */
  def s22(): Boolean =
    val atok = directToken("alice")
    if atok == "" then false
    else
      val fam = resolveAlias(atok, "%23family:localhost")
      if fam == "" then false
      else if leaveStatus(atok, fam) != 403 then false
      else
        val grp = groupRoomId(atok, "{\"name\":\"leavable\"}")
        if grp == "" then false
        else leaveStatus(atok, grp) == 200

  def resolveAlias(token: String, encodedAlias: String): String =
    val resp = MatrixHttp.request(directHs(token), "GET",
      "/_matrix/client/v1/directory/room/" + encodedAlias, "application/json", "")
    if resp.status != 200 then "" else MatrixHttp.parseRoomId(resp.body)

  def leaveStatus(token: String, roomId: String): Int =
    MatrixHttp.request(directHs(token), "POST",
      "/_matrix/client/v3/rooms/" + roomId + "/leave", "application/json", "{}").status

  /** THE COMMAND POLLER SEAM (plans 0020/0031): bob's client runs the REAL
   *  `CmdPoller` loop against the fake wifi seam (`$WATA_WIFI_CLI` /
   *  `$WATA_WIFI_JOIN` + the 0031 knobs, set by the harness) while alice —
   *  a direct admin token, no second client — queues commands through the
   *  mailbox and waits on the reports. Asserted end to end: the parked
   *  long-poll picks the commands up, the scan report carries the parsed
   *  networks (band dedupe keeping the stronger row, the hidden ssid
   *  dropped, secured off the flags), the join verdict is the ASSOCIATION
   *  outcome both ways (ok "joined HomeNet" only once the fake associates;
   *  a join to an ssid the fake never associates answers the auth-failed
   *  verdict naming the network it is still on), the fake helper's capture
   *  file proves the ssid arrived as the ONE argv argument with the PSK on
   *  stdin never argv, and wifi_off reports ok after disabling with the
   *  auto-restore firing (`enable_network` in the fake cli's log). Plus
   *  the negative: the device's own (non-admin) token cannot queue. */
  def s23(): Boolean =
    phase("bob")(c => wifiCmdRun(c))

  def wifiCmdRun(c: MatrixClient): Boolean =
    if !grabSelf(c) then false
    else
      CmdPoller.start(c)
      val ok = wifiCmdDrive(c)
      CmdPoller.stop()
      ok

  def wifiCmdDrive(c: MatrixClient): Boolean =
    val atok = directToken("alice")
    if atok == "" then false
    else if queueStatus(atok, "bob", "{\"op\":\"wifi_scan\"}") != 200 then false
    else if !scanReportGood(cmdReportWait(c, atok, "wifi_scan", 0L, 30000L)) then false
    else if queueStatus(atok, "bob",
      "{\"op\":\"wifi_join\",\"ssid\":\"HomeNet\",\"psk\":\"hunter2 pass\"}") != 200 then false
    else if !joinReportGood(cmdReportWait(c, atok, "wifi_join", 0L, 30000L)) then false
    else if !captureGood() then false
    else wifiCmdDrive2(c, atok)

  /** the 0031 legs: the auth-failed join verdict, then wifi_off + restore. */
  def wifiCmdDrive2(c: MatrixClient, atok: String): Boolean =
    val seq1 = cmdReportSeq(atok, "wifi_join")
    if seq1 == 0L then false
    else if queueStatus(atok, "bob",
      "{\"op\":\"wifi_join\",\"ssid\":\"Nope\",\"psk\":\"badpass\"}") != 200 then false
    else if !joinFailGood(cmdReportWait(c, atok, "wifi_join", seq1, 30000L)) then false
    else if queueStatus(atok, "bob", "{\"op\":\"wifi_off\",\"minutes\":1}") != 200 then false
    else if !offReportGood(cmdReportWait(c, atok, "wifi_off", 0L, 30000L)) then false
    else if !restoreFired(c, 8000L) then false
    else queueStatus(Runtime.lastAuth.accessToken, "alice", "{\"op\":\"wifi_scan\"}") == 403

  def queueStatus(token: String, user: String, body: String): Int =
    MatrixHttp.request(directHs(token), "POST", "/_wata/v1/cmd/" + user,
      "application/json", body).status

  /** the current report seq for (bob, op); 0 while none exists — what a
   *  second command on the same op passes as `before` so the wait cannot
   *  answer with the stale report. */
  def cmdReportSeq(token: String, op: String): Long =
    val r = MatrixHttp.request(directHs(token), "GET", "/_wata/v1/cmd/bob/report?op=" + op,
      "application/json", "")
    if r.status != 200 then 0L
    else WJson.longField(MatrixHttp.parseOrNull(r.body), "seq", 0L)

  /** poll the admin's report endpoint until a report with seq > `before`
   *  exists (0 = any report is THE report, a fresh server); JNull on
   *  timeout. */
  def cmdReportWait(c: MatrixClient, token: String, op: String, before: Long, timeoutMs: Long): Json =
    val hs = directHs(token)
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var out: Json = JNull()
    var run = true
    while run do
      if c.clock.nowUnixMillis() >= deadline then run = false
      else
        val r = MatrixHttp.request(hs, "GET", "/_wata/v1/cmd/bob/report?op=" + op,
          "application/json", "")
        val j = MatrixHttp.parseOrNull(r.body)
        if r.status == 200 && WJson.longField(j, "seq", 0L) > before then
          out = WJson.objField(j, "result")
          run = false
        else c.clock.sleepMs(200L)
    out

  /** the canned table parsed right: HomeNet deduped to its stronger -48 row
   *  and secured, CafeOpen open at -70, the hidden row gone. */
  def scanReportGood(result: Json): Boolean =
    if !WJson.boolField(result, "ok") then false
    else scanNetsGood(cmdArr(WJson.getField(result, "networks")))

  def cmdArr(j: Option[Json]): List[Json] = j match
    case s: Some[Json] => cmdArrItems(s.value)
    case None => Nil

  def cmdArrItems(j: Json): List[Json] = j match
    case a: JArr => a.items
    case _       => Nil

  def scanNetsGood(nets: List[Json]): Boolean = nets match
    case h :: t => netIs(h, "HomeNet", -48L, true) && scanNetsTail(t)
    case Nil  => false

  def scanNetsTail(nets: List[Json]): Boolean = nets match
    case h :: t => netIs(h, "CafeOpen", -70L, false) && cmdNil(t)
    case Nil  => false

  def cmdNil(nets: List[Json]): Boolean = nets match
    case _ :: _ => false
    case Nil  => true

  def netIs(j: Json, ssid: String, signal: Long, secured: Boolean): Boolean =
    WJson.strField(j, "ssid", "") == ssid &&
      WJson.longField(j, "signal", 0L) == signal &&
      WJson.boolField(j, "secured") == secured

  def joinReportGood(result: Json): Boolean =
    WJson.boolField(result, "ok") && WJson.strField(result, "detail", "") == "joined HomeNet"

  /** the auth-failed verdict, exact: not ok, and the detail names both the
   *  target and the network the device is still on. */
  def joinFailGood(result: Json): Boolean =
    !WJson.boolField(result, "ok") &&
      WJson.strField(result, "detail", "") == "auth failed for Nope, still on HomeNet"

  def offReportGood(result: Json): Boolean =
    WJson.boolField(result, "ok") &&
      WJson.strField(result, "detail", "") == "wifi off for 1 min; auto-restore armed"

  /** the auto-restore proof: poll the fake cli's invocation log until
   *  `enable_network` shows up (the harness sets a 300ms restore window). */
  def restoreFired(c: MatrixClient, timeoutMs: Long): Boolean =
    val path = go.sys.getenv("WATA_WIFI_CLI_LOG")
    if path == "" then false
    else restorePoll(c, path, c.clock.nowUnixMillis() + timeoutMs)

  def restorePoll(c: MatrixClient, path: String, deadline: Long): Boolean =
    var out = false
    var run = true
    while run do
      if logHas(path, "enable_network") then
        out = true
        run = false
      else if c.clock.nowUnixMillis() >= deadline then run = false
      else c.clock.sleepMs(200L)
    out

  def logHas(path: String, needle: String): Boolean =
    var raw = ""
    try raw = go.string(go.sys.readFile(path))
    catch case e: sgo.GoError => raw = ""
    raw.indexOf(needle) >= 0

  /** the fake helper's capture: the PSK came in on stdin verbatim, and no
   *  argv token carried it. */
  def captureGood(): Boolean =
    val path = go.sys.getenv("WATA_WIFI_CAPTURE")
    if path == "" then false
    else captureRead(path)

  def captureRead(path: String): Boolean =
    var raw = ""
    try raw = go.string(go.sys.readFile(path))
    catch case e: sgo.GoError => raw = ""
    if raw == "" then false
    else captureCheck(MatrixHttp.parseOrNull(raw))

  def captureCheck(j: Json): Boolean =
    WJson.strField(j, "ssid", "") == "HomeNet" &&
      WJson.strField(j, "psk", "") == "hunter2 pass" &&
      argvClean(cmdArr(WJson.getField(j, "argv")))

  def argvClean(xs: List[Json]): Boolean = xs match
    case h :: t => argvStep(h, t)
    case Nil  => true

  def argvStep(h: Json, t: List[Json]): Boolean =
    if WJson.strOr(h, "").indexOf("hunter2") >= 0 then false else argvClean(t)

  /** bob receipts TWO of alice's messages (older first), then a FRESH alice
   *  session must see BOTH marked played-by-peer. This pins the server's
   *  per-message receipt semantics (plan 0050): under Matrix's
   *  one-marker-per-user replacement, bob's second receipt erases his first,
   *  so alice's initial sync would show the double check on at most one
   *  message. */
  def s24(): Boolean =
    if !phase("bob")(c => grabSelf(c)) then false
    else
      val bobId = outId
      if !phase("alice")(c => aliceSendsTwo(c, bobId)) then false
      else
        val aliceId = outId
        if !phase("bob")(c => bobReceiptsBoth(c, aliceId)) then false
        else
          val e1 = outEvent
          val e2 = outEvent2C.get()
          phase("alice")(c => grabSelf(c) &&
            Runtime.waitForSnapshot(c,
              s => msgPeerPlayed(s, bobId, e1) && msgPeerPlayed(s, bobId, e2), 20000L))

  def aliceSendsTwo(c: MatrixClient, bobId: String): Boolean =
    if !grabSelf(c) then false
    else if !sendVoice(c, "", bobId, 100L) then false
    else if !sendVoice(c, "", bobId, 200L) then false
    else Runtime.waitForSnapshot(c, s => lastDursMatch(s, bobId, durs2()), 30000L)

  def durs2(): List[Long] =
    var ds: List[Long] = Nil
    ds = 200L :: ds
    ds = 100L :: ds
    ds

  /** receipt the OLDER message first, then the newer — exactly the order that
   *  loses the first receipt under replacement — and wait until bob's own
   *  snapshot shows both played, so both POSTs have round-tripped before the
   *  phase ends. Leaves the older event id in `outEventC`, the newer in
   *  `outEvent2C`. */
  def bobReceiptsBoth(c: MatrixClient, aliceId: String): Boolean =
    if !grabSelf(c) then false
    else if !Runtime.waitForSnapshot(c, s => lastDursMatch(s, aliceId, durs2()), 30000L) then false
    else if !stashMsgWithDur(Runtime.lastSnap, aliceId, 100L) then false
    else
      val room = outRoom
      val e1 = outEvent
      if !stashMsgWithDur(Runtime.lastSnap, aliceId, 200L) then false
      else
        val e2 = outEvent
        Runtime.sendAction(c, ActReceipt(room, e1))
        Runtime.sendAction(c, ActReceipt(room, e2))
        outEventC.set(e1)
        outEvent2C.set(e2)
        Runtime.waitForSnapshot(c,
          s => msgPlayed(s, aliceId, e1) && msgPlayed(s, aliceId, e2), 20000L)

  /** the message with `eventId` is marked played by a PEER of its sender. */
  def msgPeerPlayed(s: StateSnapshot, contactId: String, eventId: String): Boolean =
    findConv(s.conversations, contactId) match
      case cv: Some[Conversation] => peerPlayedIn(cv.value.messages, eventId)
      case None  => false

  def peerPlayedIn(ms: List[VoiceMessage], eventId: String): Boolean = ms match
    case m :: t => peerPlayedStep(m, t, eventId)
    case Nil  => false

  def peerPlayedStep(m: VoiceMessage, t: List[VoiceMessage], eventId: String): Boolean =
    if m.id == eventId && m.playedByPeer then true else peerPlayedIn(t, eventId)

  /** poll the transport's own verdict (`Enrol.refused()`, the boot screen's). */
  def waitRefused(c: MatrixClient, timeoutMs: Long): Boolean =
    val deadline = c.clock.nowUnixMillis() + timeoutMs
    var out = false
    var run = true
    while run do
      if Enrol.refused() then
        out = true
        run = false
      else if c.clock.nowUnixMillis() >= deadline then run = false
      else c.clock.sleepMs(50L)
    out
