import language.experimental.saferExceptions

/** Playback identities stay in Sgola; native code only sees an opaque token. */
case class PhonePlayRequest(token: String, room: String, event: String, url: String)
case class PhonePlayQueue(current: String, requests: List[PhonePlayRequest],
  pending: Option[PhonePlayRequest], stopping: Boolean)

object PhonePlayback:
  private val sequence: sgo.Atomic[Int] = sgo.atomic(0)
  private val queue: sgo.Atomic[PhonePlayQueue] =
    sgo.atomic(PhonePlayQueue("", Nil, None, false))

  def reset(): Unit = queue.set(PhonePlayQueue("", Nil, None, false))

  def currentToken(): String = queue.get().current

  def request(st: PumpSt, client: MatrixClient, room: String,
      event: String, url: String): PumpSt =
    val q = queue.get()
    lookup(q.requests, q.current) match
      case old: Some[PhonePlayRequest] =>
        if old.value.room == room && old.value.event == event then
          val p = go.iosplayback.snapshot()
          if p.active && p.token == q.current then
            val accepted = go.iosplayback.setPaused(p.generation, !p.paused)
          st
        else
          val next = PhonePlayRequest("phone-" + sequence.update(n => n + 1), room, event, url)
          queue.set(PhonePlayQueue(q.current, q.requests, Some(next), true))
          step()
          st
      case None =>
        start(st, client, PhonePlayRequest("phone-" + sequence.update(n => n + 1), room, event, url))

  def start(st: PumpSt, client: MatrixClient, req: PhonePlayRequest): PumpSt =
    val q = queue.get()
    queue.set(PhonePlayQueue(req.token, req :: keep(q.requests, 31), None, false))
    Runtime.sendAction(client, ActPlayTagged(req.url, req.token))
    Pump.withWata(st, WataLogic.withPlaying(st.wata, true, req.room, req.event))

  /** A request may still be downloading when another sound is active. Never
   *  attach that sound's controls/progress to this request. Cancel a replaced
   *  request once it reaches the player, then start its pending replacement. */
  def step(): Unit =
    val q = queue.get()
    val p = go.iosplayback.snapshot()
    val known = lookup(q.requests, p.token) match
      case _: Some[PhonePlayRequest] => true
      case None => false
    if p.active && ((q.stopping && p.token == q.current) ||
        (known && p.token != q.current) || (q.current != "" && p.token == "")) then
      val stopped = go.iosplayback.stop(p.generation)

  /** Receipt the request that completed, including an older request whose
   *  completion raced a replacement. Cancellation/error never takes this path. */
  def completed(st: PumpSt, client: MatrixClient, token: String,
      success: Boolean, fetchFailed: Boolean): PumpSt =
    val q = queue.get()
    lookup(q.requests, token) match
      case req: Some[PhonePlayRequest] =>
        if success then Runtime.sendAction(client, ActReceipt(req.value.room, req.value.event))
      case None => ()
    var out = st
    if token == q.current then
      out = Pump.withWata(out, WataLogic.withPlaying(out.wata, false, "", ""))
      if !success && !q.stopping then
        PttChan.notePlayFailed()
        out = Pump.withWata(out, WataLogic.notifyPlayError(out.wata, fetchFailed))
      queue.set(PhonePlayQueue("", without(q.requests, token), None, false))
      q.pending match
        case next: Some[PhonePlayRequest] => out = start(out, client, next.value)
        case None => ()
    else queue.set(PhonePlayQueue(q.current, without(q.requests, token), q.pending, q.stopping))
    out

  def cancel(st: PumpSt): PumpSt =
    val q = queue.get()
    queue.set(PhonePlayQueue("", q.requests, None, false))
    step()
    Pump.withWata(st, WataLogic.withPlaying(st.wata, false, "", ""))

  def stopAll(): Unit =
    val p = go.iosplayback.snapshot()
    if p.active then
      val stopped = go.iosplayback.stop(p.generation)
    reset()

  def lookup(rs: List[PhonePlayRequest], token: String): Option[PhonePlayRequest] = rs match
    case h :: t => if h.token == token then Some(h) else lookup(t, token)
    case Nil => None

  // WORKAROUND [WATA-CLIENT-LIST-CARRIER-CONSUMERS]: rebuild the suffix
  // instead of returning a bare List tail across the current native boundary.
  def without(rs: List[PhonePlayRequest], token: String): List[PhonePlayRequest] = rs match
    case h :: t => if h.token == token then without(t, token) else h :: without(t, token)
    case Nil => Nil

  def keep(rs: List[PhonePlayRequest], n: Int): List[PhonePlayRequest] =
    if n <= 0 then Nil
    else rs match
      case h :: t => h :: keep(t, n - 1)
      case Nil => Nil

package go {
  @go.bind("github.com/adriaanm/wata/go-pkgs/macaudio")
  object iosplayback:
    case class PlaybackState(
      @go.name("Token") token: String,
      @go.name("Generation") generation: Long,
      @go.name("Active") active: Boolean,
      @go.name("Paused") paused: Boolean,
      @go.name("PositionMs") positionMs: Long,
      @go.name("DurationMs") durationMs: Long,
      @go.name("Stopped") stopped: Boolean
    ):
      override def toString: String = go.native
    @go.name("PlaybackSnapshot") def snapshot(): PlaybackState = ???
    @go.name("SetPlaybackPaused") def setPaused(generation: Long, paused: Boolean): Boolean = ???
    @go.name("StopPlayback") def stop(generation: Long): Boolean = ???
}
