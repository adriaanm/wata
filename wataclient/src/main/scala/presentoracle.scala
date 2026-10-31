/** Portable snapshot fixtures for plan 0082's shared presentation contract.
 *  Every card/row field is reported, in render order. Fixtures cover identity,
 *  roster colours, outbox prefixes and delivery/time state independently of
 *  any renderer. No view, platform, clock or runtime state. */
object PresentOracle:
  val NOW = 907200000L // 11 Jan 1970, 12:00 UTC
  val SELF = "@alice:test"

  case class Fixture(label: String, snap: StateSnapshot, selfId: String,
    playingRoom: String, playingId: String, unsent: List[String], refused: List[String])

  def message(id: String, sender: String, duration: Long, age: Long,
      played: Boolean, peer: Boolean, favorite: Boolean): VoiceMessage =
    VoiceMessage(id, User(sender, ""), "mxc://test/" + id, duration,
      NOW - age, played, peer, favorite)

  def conversation(room: String, kind: ConversationType, contact: String,
      name: String, messages: List[VoiceMessage], unheard: Int): Conversation =
    Conversation(room, kind, contact != "", Contact(User(contact, name)),
      messages, unheard, name)

  def snapshot(cs: List[Conversation], hasFamily: Boolean): StateSnapshot =
    StateSnapshot(Syncing(), true, User(SELF, "Alice"), Nil, cs,
      hasFamily, Family("!family", "Moors", Nil), true)

  def fixtures(): List[Fixture] =
    val messages =
      message("$future", "@bob:test", 1000L, -60000L, false, true, false) ::
      message("$new", "@bob:test", 2000L, 10000L, false, false, true) ::
      message("$mine", SELF, 3500L, 20000L, false, false, false) ::
      message("$heard", "@carol:test", 4000L, 60000L, true, true, false) ::
      message("$peer", SELF, 5000L, 120000L, false, true, true) ::
      message("$left", "@left:test", 6000L, 86400000L, false, false, false) ::
      message("$old", "@bob:test", 7000L, 691200000L, true, false, false) :: Nil
    val cs = conversation("!family", FamilyConv(), "", "", messages, 3) ::
      conversation("!bob", DmConv(), "@bob:test", "Bob", Nil, 0) ::
      conversation("", DmConv(), "@carol:test", "Carol", Nil, 0) ::
      conversation("!kids", GroupConv(), "", "Kids",
        message("$group", "@bob:test", 8000L, 7200000L, false, false, false) :: Nil, 1) ::
      conversation("!unknown", DmConv(), "", "", Nil, 0) ::
      conversation("!blank", GroupConv(), "", "", Nil, 0) :: Nil
    val snap = snapshot(cs, true)
    val queued = "!family" :: "!bob" :: "!bob" :: "@bob:test" :: "@carol:test" :: "!kids" :: Nil
    val fallback = conversation("!family", FamilyConv(), "", "", Nil, 0) ::
      // A contact with no display name, and a group whose name is "?".
      Conversation("", DmConv(), true, Contact(User("@quiet:test", "")), Nil, 0, "") ::
      conversation("!question", GroupConv(), "", "?", Nil, 0) ::
      conversation("", DmConv(), "", "", Nil, 0) :: Nil
    val anonymous = conversation("!anonymous", GroupConv(), "", "Anonymous",
      message("$anonymous", "", 9000L, 0L, false, true, false) :: Nil, 1)
    val prefix = snapshot(conversation("!prefix", DmConv(), "@bob:test", "Bob",
      message("$prefix", SELF, 900L, 60000L, false, false, false) :: Nil, 0) :: Nil, false)
    Fixture("queued/refused/playing", snap, SELF, "!family", "$future", queued,
      "!bob" :: "unrelated" :: Nil) ::
    Fixture("settled", snap, SELF, "", "", Nil, Nil) ::
    Fixture("reordered roster", snapshot(ListOps.reverse(cs), true), SELF,
      "", "$peer", Nil, Nil) ::
    Fixture("fallback names/keys", snapshot(fallback, false), SELF,
      "", "", "" :: Nil, "" :: Nil) ::
    Fixture("unknown self", snapshot(anonymous :: Nil, false), "",
      "", "", Nil, Nil) ::
    Fixture("empty", snapshot(Nil, false), "", "", "", Nil, Nil) ::
    Fixture("refused prefix and timeline", prefix, SELF, "", "",
      "!prefix" :: "@bob:test" :: "!prefix" :: Nil, "!prefix" :: Nil) ::
    Fixture("refused only", prefix, SELF, "", "", Nil, "@bob:test" :: Nil) :: Nil

  def showCard(c: Present.CardData): String =
    "  card key=\"" + c.key + "\" name=\"" + c.name + "\" color=" + c.color +
      " state=\"" + c.state + "\" unheard=" + c.unheard +
      " mark=" + c.mark + " sending=" + c.sending + "\n"

  def showCards(cs: List[Present.CardData]): String =
    var out = ""
    var cur = cs
    var going = true
    while going do
      cur match
        case h :: t => out = out + showCard(h); cur = t
        case Nil => going = false
    out

  def showRow(r: Present.RowData): String =
    "    row " + r.key + " ms=" + r.durationMs + " own=" + r.own +
      " color=" + r.color + " unheard=" + r.unheard +
      " delivery=" + r.delivery + "/" + Delivery.showState(r.delivery) + " stamp=\"" + r.stamp +
      "\" exact=\"" + r.exactStamp + "\" scrub=\"" + r.scrub +
      "\" playing=" + r.playing + " favorite=" + r.favorite + "\n"

  def showThread(key: String, synthetic: Int, rs: List[Present.RowData]): String =
    var out = "  thread key=\"" + key + "\" synthetic=" + synthetic + "\n"
    var cur = rs
    var going = true
    while going do
      cur match
        case h :: t => out = out + showRow(h); cur = t
        case Nil => going = false
    out

  def fixtureReport(): String =
    var out = ""
    var fs = fixtures()
    var more = true
    while more do
      fs match
        case f :: ft =>
          out = out + "== " + f.label + " ==\n" + showCards(
            Present.cards(f.snap, NOW, f.playingRoom, f.unsent, f.refused))
          var cs = f.snap.conversations
          var going = true
          while going do
            cs match
              case c :: ct =>
                out = out + showThread(Present.convKey(c),
                  Present.synthCount(c, f.unsent, f.refused),
                  Present.rows(f.snap, c, f.selfId, NOW, f.playingId, f.unsent, f.refused))
                cs = ct
              case Nil => going = false
          fs = ft
        case Nil => more = false
    out

  def report(): String =
    var out = fixtureReport() + "== age boundaries ==\n"
    var ages = -1L :: 0L :: 59999L :: 60000L :: 3599999L :: 3600000L ::
      86399999L :: 86400000L :: 8640000000L :: Nil
    var going = true
    while going do
      ages match
        case age :: t =>
          out = out + "  age=" + age + " => " + Present.ageStr(NOW, NOW - age) + "\n"
          ages = t
        case Nil => going = false
    out
