/** The phone reports sync health; it does not infer health from handset interfaces. */
sealed trait NetHealth derives CanEqual
case class NetLive() extends NetHealth
case class NetReconnecting() extends NetHealth
case class NetDown() extends NetHealth
case class NetState(health: NetHealth)

object NetStatus:
  private val everLiveC: sgo.Atomic[Boolean] = sgo.atomic(false)
  private val lastLogC: sgo.Atomic[Int] = sgo.atomic(-1)
  private val logZeroC: sgo.Atomic[Long] = sgo.atomic(0L)
  def reset(): Unit =
    everLiveC.set(false)
    lastLogC.set(-1)
    lastCountsC.set(-1)
    lastBeatC.set(0L)
    logZeroC.set(0L)
  def everLive(): Boolean = everLiveC.get()
  def poll(c: ConnectionState): NetState =
    val h = healthTag(c)
    if h == 0 then everLiveC.set(true)
    NetState(healthOf(h))
  def clockOk(): Boolean = go.time.nowUnixMilli() >= 1735689600000L
  def logTransition(c: ConnectionState, clock: Boolean): Unit =
    val key = connTag(c) * 10 + (if clock then 1 else 0)
    if lastLogC.getAndSet(key) != key then
      if logZeroC.get() == 0L then logZeroC.set(go.time.nowUnixMilli())
      val secs = (go.time.nowUnixMilli() - logZeroC.get()) / 1000L
      println("net: +" + secs + "s conn=" + connName(c) + " clock=" + clockName(clock))

  def connTag(c: ConnectionState): scala.Int = c match
    case _: Connected        => 0
    case _: Syncing          => 1
    case _: Connecting       => 2
    case _: ConnError        => 3
    case _: Disconnected     => 4
    case _: ConnAuthRejected => 5

  def connName(c: ConnectionState): String = c match
    case _: Connected        => "connected"
    case _: Syncing          => "syncing"
    case _: Connecting       => "connecting"
    case _: ConnError        => "error"
    case _: Disconnected     => "disconnected"
    case _: ConnAuthRejected => "rejected"

  def clockName(ok: Boolean): String = if ok then "set" else "UNSET"

  private val lastCountsC: sgo.Atomic[scala.Int] = sgo.atomic(-1)
  private val lastBeatC: sgo.Atomic[Long] = sgo.atomic(0L)
  val BEAT_MS: Long = 60000L

  def logSnapshot(s: StateSnapshot, c: ConnectionState): Unit =
    val convs = listLen(s.conversations)
    val msgs = totalMessages(s.conversations)
    val unplayed = totalUnplayed(s.conversations)
    val key = (convs * 1000000) + (msgs * 1000) + unplayed
    val now = go.time.nowUnixMilli()
    val beat = lastBeatC.get()
    val due = beat == 0L || (now - beat) >= BEAT_MS
    if lastCountsC.get() != key || due then
      lastCountsC.set(key)
      lastBeatC.set(now)
      if logZeroC.get() == 0L then logZeroC.set(now)
      val secs = (now - logZeroC.get()) / 1000L
      println("have: +" + secs + "s conv=" + intStr(convs) + " msgs=" + intStr(msgs) +
        " unplayed=" + intStr(unplayed) + " conn=" + connName(c))

  def intStr(n: scala.Int): String = "" + n

  def listLen(xs: List[Conversation]): scala.Int = xs match
    case _: Nil.type => 0
    case c: ::[Conversation] => 1 + listLen(c.tail)

  def totalMessages(xs: List[Conversation]): scala.Int = xs match
    case _: Nil.type => 0
    case c: ::[Conversation] => msgLen(c.head.messages) + totalMessages(c.tail)

  def msgLen(xs: List[VoiceMessage]): scala.Int = xs match
    case _: Nil.type => 0
    case c: ::[VoiceMessage] => 1 + msgLen(c.tail)

  def totalUnplayed(xs: List[Conversation]): scala.Int = xs match
    case _: Nil.type => 0
    case c: ::[Conversation] => c.head.unplayedCount + totalUnplayed(c.tail)

  def healthTag(c: ConnectionState): scala.Int = c match
    case _: Connected    => 0
    case _: Syncing      => 0
    case _: Connecting   => 1
    case _: ConnError    => 1
    case _: Disconnected => 2
    // a rejected login is not "coming back": the credentials are the problem,
    // so it reads as down (red, no `..`) rather than as a reconnect.
    case _: ConnAuthRejected => 2

  def healthOf(tag: scala.Int): NetHealth =
    if tag == 0 then NetLive() else if tag == 1 then NetReconnecting() else NetDown()

