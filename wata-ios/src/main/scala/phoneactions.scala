/** Phone session state and actions. Native screens consume portable Present data. */
sealed trait WataView derives CanEqual
case class VContacts() extends WataView
case class VConversation() extends WataView
sealed trait KeyState derives CanEqual
case class Pressed() extends KeyState
case class Released() extends KeyState
case class Repeat() extends KeyState
object PhoneInput:
  def isPressed(ks: KeyState): Boolean = ks match
    case _: Pressed => true
    case _ => false

case class WataState(
  view: WataView,
  selected: Int,
  convContactIdx: Int,
  conversationKey: String,
  pttHeld: Boolean,
  pttHoldTime: Double,
  playing: Boolean,
  playingRoom: String,
  playingId: String,
  sendError: Boolean,
  sendOk: Boolean,
  playError: Boolean,
  noAudio: Boolean,
  micError: Boolean,
  statusTimer: Double,
  captureLevel: Int,
  pendingOneshots: List[Action])

object WataLogic:
  def initial(): WataState =
    WataState(VContacts(), 0, 0, "", false, 0.0, false, "", "", false, false, false, false, false, 0.0, 0, Nil)

  def withView(s: WataState, v: WataView): WataState =
    WataState(v, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, s.pendingOneshots)

  def withSel(s: WataState, sel: Int): WataState =
    WataState(s.view, sel, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, s.pendingOneshots)

  def enterConv(s: WataState, idx: Int, key: String): WataState =
    WataState(VConversation(), s.selected, idx, key, s.pttHeld, s.pttHoldTime, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, s.pendingOneshots)

  def withPtt(s: WataState, held: Boolean, hold: Double): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, held, hold, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, s.pendingOneshots)

  def withCapLevel(s: WataState, level: Int): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, level, s.pendingOneshots)

  def withPlaying(s: WataState, playing: Boolean, room: String, id: String): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, playing, room, id, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, s.pendingOneshots)

  def withFlash(s: WataState, hold: Double, timer: Double, sendErr: Boolean, sendOk: Boolean, playErr: Boolean, micErr: Boolean): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, hold, s.playing, s.playingRoom, s.playingId, sendErr, sendOk, playErr, s.noAudio, micErr, timer, s.captureLevel, s.pendingOneshots)

  def withPlayErr(s: WataState, playing: Boolean, playErr: Boolean, noAudio: Boolean, timer: Double): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, playing, "", "", s.sendError, s.sendOk, playErr, noAudio, s.micError, timer, s.captureLevel, s.pendingOneshots)

  def withPendingOneshots(s: WataState, pending: List[Action]): WataState =
    WataState(s.view, s.selected, s.convContactIdx, s.conversationKey, s.pttHeld, s.pttHoldTime, s.playing, s.playingRoom, s.playingId, s.sendError, s.sendOk, s.playError, s.noAudio, s.micError, s.statusTimer, s.captureLevel, pending)

  def pttInput(s: WataState, ks: KeyState, ctx: FrameCtx): WataState = ks match
    case Pressed()  => pttPress(s, ctx)
    case Released() => pttRelease(s, ctx)
    case _          => s

  def pttPress(s: WataState, ctx: FrameCtx): WataState =
    var out = s
    if !s.pttHeld then
      ctx.audioCmds.trySend(AcRecordStart())

      out = withCapLevel(withPtt(s, true, 0.0), 0)
    out

  def pttRelease(s: WataState, ctx: FrameCtx): WataState =
    var out = s
    if s.pttHeld then
      ctx.audioCmds.trySend(AcRecordStop())
      out = withPtt(s, false, s.pttHoldTime)
    out

  def enterConversation(s: WataState, ctx: FrameCtx): WataState =
    ackOutbox(ctx, s.selected)
    convAt(ctx.snap, s.selected) match
      case c: Some[Conversation] => enterConv(s, s.selected, Present.convKey(c.value))
      case None => s

  def ackOutbox(ctx: FrameCtx, idx: scala.Int): Unit =
    convAt(ctx.snap, idx) match
      case c: Some[Conversation] => ackKeys(ctx, c.value)
      case None => ()

  def ackKeys(ctx: FrameCtx, conv: Conversation): Unit =
    if conv.roomId != "" then Runtime.sendAction(ctx.client, ActAckOutbox(conv.roomId))
    if conv.hasContact then Runtime.sendAction(ctx.client, ActAckOutbox(conv.contact.user.id))

  val MAX_PENDING_ONESHOTS = 8

  def offerOneshot(s: WataState, ctx: FrameCtx, a: Action): WataState =
    if ClientHandle.sendAction(ctx.client, a) then s
    else if hasOneshot(s.pendingOneshots, a) then s
    else if lenActions(s.pendingOneshots) >= MAX_PENDING_ONESHOTS then s
    else withPendingOneshots(s, appendAction(s.pendingOneshots, a))

  def retryOneshots(s: WataState, ctx: FrameCtx): WataState = s.pendingOneshots match
    case h :: t =>
      if ClientHandle.sendAction(ctx.client, h) then withPendingOneshots(s, t) else s
    case Nil => s

  def sameOneshot(a: Action, b: Action): Boolean = a match
    case x: ActRedact => b match
      case y: ActRedact => x.roomId == y.roomId && x.eventId == y.eventId
      case _ => false
    case x: ActFavorite => b match
      case y: ActFavorite => x.roomId == y.roomId && x.eventId == y.eventId
      case _ => false
    case _ => false

  def hasOneshot(l: List[Action], a: Action): Boolean = l match
    case h :: t => if sameOneshot(h, a) then true else hasOneshot(t, a)
    case Nil => false

  def lenActions(l: List[Action]): scala.Int = l match
    case h :: t => 1 + lenActions(t)
    case Nil => 0

  def appendAction(l: List[Action], a: Action): List[Action] = l match
    case h :: t => h :: appendAction(t, a)
    case Nil => a :: Nil

  def update(s: WataState, dt: Double, ctx: FrameCtx): WataState =
    val out = tickTimers(retryOneshots(s, ctx), dt, ctx)
    reconcile(out, ctx)

  /** Re-find the open conversation before actions when sync changes roster order. */
  def reconcile(out: WataState, ctx: FrameCtx): WataState = out.view match
    case _: VConversation =>
      val idx = indexOfConversation(ctx.snap.conversations, out.conversationKey, 0)
      if idx < 0 then withView(out, VContacts())
      else enterConv(out, idx, out.conversationKey)
    case _ => out

  def tickTimers(s: WataState, dt: scala.Double, ctx: FrameCtx): WataState =
    val hold = if s.pttHeld then s.pttHoldTime + dt else s.pttHoldTime
    var out = withFlash(s, hold, s.statusTimer, s.sendError, s.sendOk, s.playError, s.micError)
    if s.statusTimer > 0.0 then
      val t = s.statusTimer - dt
      if t <= 0.0 then out = withFlash(s, hold, 0.0, false, false, false, false)
      else out = withFlash(s, hold, t, s.sendError, s.sendOk, s.playError, s.micError)
    out

  /** Tagged playback completes in PhonePlayback. Untagged chimes cannot receipt a clip. */
  def onAudioEvent(s: WataState, e: AudioEvt, ctx: FrameCtx): WataState = e match
    case d: AeRecordingDone =>
      uploadRecording(ctx, s, d.ogg, d.durationMs)
      s
    case _: AeRecordingError => withFlash(s, s.pttHoldTime, 2.0, false, s.sendOk, s.playError, true)
    case l: AeCaptureLevel => withCapLevel(s, l.level)
    case _ => s

  def uploadRecording(ctx: FrameCtx, s: WataState, ogg: Bytes, durationMs: Long): Unit =
    val idx = indexOfConversation(ctx.snap.conversations, s.conversationKey, 0)
    convAt(ctx.snap, idx) match
      case c: Some[Conversation] =>
        val contactId = if c.value.hasContact then c.value.contact.user.id else ""
        Runtime.sendAction(ctx.client, ActSendVoice(c.value.roomId, contactId, ogg, durationMs))
      case None => ()

  def notifySend(s: WataState, isError: Boolean): WataState =
    var out = withFlash(s, s.pttHoldTime, 1.5, false, true, s.playError, s.micError)
    if isError then out = withFlash(s, s.pttHoldTime, 2.0, true, false, s.playError, s.micError)
    out

  def notifyPlayError(s: WataState, fetchFailed: Boolean): WataState =
    withPlayErr(s, false, true, !fetchFailed, 2.0)

  def durStr(ms: Long): String =
    val secs = (ms / 1000L).toInt
    val m = secs / 60
    val sPart = secs % 60
    val pad = if sPart < 10 then "0" else ""
    "" + m + ":" + pad + sPart

  def convAt(snap: StateSnapshot, i: scala.Int): Option[Conversation] = nthConv(snap.conversations, i)

  def nthConv(cs: List[Conversation], i: scala.Int): Option[Conversation] =
    if i < 0 then None
    else cs match
      case h :: t => nthConvStep(h, t, i)
      case Nil  => None

  def nthConvStep(h: Conversation, t: List[Conversation], i: scala.Int): Option[Conversation] =
    if i == 0 then Some(h) else nthConv(t, i - 1)

  def msgIndexOf(snap: StateSnapshot, convIdx: scala.Int, id: String): scala.Int =
    convAt(snap, convIdx) match
      case c: Some[Conversation] => msgIndexIn(c.value.messages, id)
      case None => -1

  def msgIndexIn(ms: List[VoiceMessage], id: String): scala.Int =
    var out = -1
    var i = 0
    var cur = ms
    var going = true
    while going do
      cur match
        case h :: t =>
          val hid: String = h.id
          if hid == id then
            out = i
            going = false
          else
            i += 1
            cur = t
        case Nil => going = false
    out

  def selectedMsg(snap: StateSnapshot, convIdx: scala.Int, msgIdx: scala.Int): Option[VoiceMessage] =
    convAt(snap, convIdx) match
      case c: Some[Conversation] => msgAt(c.value.messages, msgIdx)
      case None => None

  def msgAt(ms: List[VoiceMessage], i: scala.Int): Option[VoiceMessage] =
    if i < 0 then None
    else ms match
      case h :: t => msgAtStep(h, t, i)
      case Nil  => None

  def msgAtStep(h: VoiceMessage, t: List[VoiceMessage], i: scala.Int): Option[VoiceMessage] =
    if i == 0 then Some(h) else msgAt(t, i - 1)

  def indexOfConversation(cs: List[Conversation], key: String, i: Int): Int = cs match
    case h :: t =>
      if Present.convKey(h) == key || (h.hasContact && h.contact.user.id == key) then i
      else indexOfConversation(t, key, i + 1)
    case Nil => -1

/** Worker-owned snapshot and queues for one frame's actions. */
case class FrameCtx(snap: StateSnapshot, connection: ConnectionState, client: MatrixClient,
  audioCmds: sgo.Chan[AudioCmd], audioEvts: sgo.Chan[AudioEvt])
