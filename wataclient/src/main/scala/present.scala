/** WHAT A CARD AND A ROW SAY — the client-independent facts behind the contact
 *  and message screens (plan 0079).
 *
 *  The handset draws these facts; a native phone can lay them out in UIKit.
 *  Surfaces choose their geometry, not different answers. So the naming
 *  (`convName`: family, group, contact), the roster's colours (one assignment
 *  for the whole roster — see `Palette.forRoster`), the outbox marks and the
 *  "3d ago" line live HERE, beside `Palette` and `Stamps`.
 *
 *  Records, not views: no rectangle, no font, no `View`. A surface decides
 *  how big a card is; this file decides what is on it.
 */
object Present:

  /** one conversation, as a contact card says it. */
  case class CardData(
    // the conversation's identity — the differ's key on the drawn clients
    key: String,
    name: String,
    color: scala.Int,
    // the one line of state under the name: "playing", "just now", "3d ago",
    // "no messages" — with the queued-send suffix when nothing louder applies
    state: String,
    unheard: scala.Int,
    // 0 = nothing of ours is pending, 1 = still queued, 2 = it will never
    // arrive. Only 2 is loud enough for a band; 1 rides the state line.
    mark: scala.Int,
    // how many sends are queued for this conversation — the state line's
    // suffix's count while `mark == 1`.
    sending: scala.Int
  )

  /** one message, as the thread says it. */
  case class RowData(
    // the differ's key: the event id, or a synthetic outbox key
    key: String,
    durationMs: Long,
    own: Boolean,
    // the bar's colour: the speaker's roster hue, `Palette.MINE` for mine
    color: scala.Int,
    // received by me and not yet played — full ink and the unheard cap
    unheard: Boolean,
    // Delivery.* — NONE on received rows
    delivery: scala.Int,
    // the collapsed back-off label ("" = the column stays empty)
    stamp: String,
    // the exact hh:mm, for the one row that is playing
    exactStamp: String,
    // the scrub chip's spelling for this row (`Stamps.scrub`); "" on a
    // synthetic outbox row, whose centre hides the chip
    scrub: String,
    playing: Boolean,
    favorite: Boolean
  )

  /** (subject id, hue) for every conversation — the roster's one assignment,
   *  restated as pairs a sender id can be looked up in. */
  case class HuePair(id: String, color: scala.Int)

  // ---- the facts ------------------------------------------------------------

  def convName(snap: StateSnapshot, conv: Conversation): String =
    if isFamily(conv.convType) then familyName(snap)
    else if isGroup(conv.convType) then conv.name
    else if conv.hasContact then conv.contact.user.displayName
    else "?"

  def familyName(snap: StateSnapshot): String =
    var out = "Family"
    if snap.hasFamily then out = snap.family.name
    out

  def isFamily(t: ConversationType): Boolean = t match
    case _: FamilyConv => true
    case _: GroupConv  => false
    case _: DmConv     => false

  def isGroup(t: ConversationType): Boolean = t match
    case _: GroupConv  => true
    case _: FamilyConv => false
    case _: DmConv     => false

  /** a conversation's identity: its room, or its contact for a DM room that
   *  does not exist yet — the same pairing `convKeyed` matches outbox keys by,
   *  so a row and the marks meant for it always name the same thing. */
  def convKey(conv: Conversation): String =
    var out = ""
    if conv.hasContact then out = conv.contact.user.id
    if conv.roomId != "" then out = conv.roomId
    out

  /** does one of the keys name this conversation — by room, or by contact for
   *  a DM room that did not exist when the send was queued? */
  def convKeyed(keys: List[String], conv: Conversation): Boolean =
    var out = false
    if conv.roomId != "" && hasKey(keys, conv.roomId) then out = true
    if conv.hasContact && hasKey(keys, conv.contact.user.id) then out = true
    out

  def hasKey(keys: List[String], k: String): Boolean =
    var out = false
    var cur = keys
    var going = true
    while going do
      cur match
        case h :: t =>
          if h == k then
            out = true
            going = false
          else cur = t
        case Nil => going = false
    out

  def countKey(keys: List[String], k: String): scala.Int =
    var n = 0
    var cur = keys
    var going = true
    while going do
      cur match
        case h :: t =>
          if h == k then n += 1
          cur = t
        case Nil => going = false
    n

  /** 0 = nothing pending, 1 = something of ours is still queued, 2 = something
   *  of ours will never arrive. The louder one wins: a lost message is worth
   *  more than a waiting one. */
  def outboxMark(unsent: List[String], undelivered: List[String],
      conv: Conversation): scala.Int =
    var out = 0
    if convKeyed(unsent, conv) then out = 1
    if convKeyed(undelivered, conv) then out = 2
    out

  /** how many sends are queued for this conversation. */
  def outboxSending(unsent: List[String], conv: Conversation): scala.Int =
    var n = 0
    if conv.roomId != "" then n = n + countKey(unsent, conv.roomId)
    if conv.hasContact then n = n + countKey(unsent, conv.contact.user.id)
    n

  /** when it arrived, as the short column a list has room for: "now", "3m",
   *  "5h", "2d" (clamped at 99d). `Stamps` is the message thread's longer
   *  back-off; this is the card's one line. */
  def ageStr(nowMs: Long, ts: Long): String =
    val diff = nowMs - ts
    if diff < 60000L then "now"
    else if diff < 3600000L then "" + (diff / 60000L).toInt + "m"
    else if diff < 86400000L then "" + (diff / 3600000L).toInt + "h"
    else
      var d = (diff / 86400000L).toInt
      if d > 99 then d = 99
      "" + d + "d"

  /** the one line under a full-bleed name: what this conversation is doing, or
   *  when it last said anything. The message list is newest-first. */
  def stateOf(conv: Conversation, nowMs: Long, playingRoom: String): String =
    if playingRoom != "" && playingRoom == conv.roomId then "playing"
    else conv.messages match
      case h :: _ =>
        val a = ageStr(nowMs, h.timestamp)
        if a == "now" then "just now" else a + " ago"
      case Nil => "no messages"

  /** the queued-send suffix on the state line: "just now - 1 sending" while
   *  sends are queued and nothing louder applies — the red "not sent" band
   *  outranks, and then the line stays plain. The separator is " - " because
   *  the handset's strikes cover printable ASCII only (0x20..0x7E). */
  def stateWithSending(base: String, mark: scala.Int, sending: scala.Int): String =
    if mark == 1 && sending > 0 then base + " - " + sendingText(sending)
    else base

  def sendingText(n: scala.Int): String =
    if n <= 1 then "1 sending" else "" + n + " sending"

  // ---- the builders ---------------------------------------------------------

  /** the cards this snapshot holds, in list order.
   *
   *  The colours are taken for the WHOLE roster at once (`Palette.forRoster`)
   *  rather than one conversation at a time: eight hues and a per-id hash makes
   *  two of five contacts the same colour about four times in five, and a card
   *  that is not a distinguishable colour is a card that says nothing. */
  def cards(snap: StateSnapshot, nowMs: Long, playingRoom: String,
      unsent: List[String], undelivered: List[String]): List[CardData] =
    var subs: List[String] = Nil
    var cs = snap.conversations
    var g0 = true
    while g0 do
      cs match
        case c :: t =>
          subs = Palette.subjectOf(c.convType, c.hasContact,
            c.contact.user.id, c.roomId) :: subs
          cs = t
        case Nil => g0 = false
    var cols = Palette.forRoster(ListOps.reverse(subs))
    var acc: List[CardData] = Nil
    var cur = snap.conversations
    var going = true
    while going do
      cur match
        case c :: t =>
          cols match
            case col :: ct =>
              acc = cardOf(snap, c, col, nowMs, playingRoom, unsent, undelivered) :: acc
              cols = ct
            case Nil => ()
          cur = t
        case Nil => going = false
    ListOps.reverse(acc)

  def cardOf(snap: StateSnapshot, conv: Conversation, color: scala.Int,
      nowMs: Long, playingRoom: String, unsent: List[String],
      undelivered: List[String]): CardData =
    var name = convName(snap, conv)
    if name == "" || name == "?" then name = "Chat"
    val mark = outboxMark(unsent, undelivered, conv)
    val snd = outboxSending(unsent, conv)
    CardData(convKey(conv), name, color,
      stateWithSending(stateOf(conv, nowMs, playingRoom), mark, snd),
      conv.unplayedCount, mark, snd)

  /** the synthetic prefix length: row selection must subtract exactly the
   *  rows the builder adds before addressing the timeline. */
  def synthCount(conv: Conversation, unsent: List[String],
      undelivered: List[String]): scala.Int =
    var n = outboxSending(unsent, conv)
    if convKeyed(undelivered, conv) then n += 1
    n

  /** the rows of one conversation, newest first, with the outbox's synthetic
   *  rows on top and the stamps collapsed.
   *
   *  Speaker colours come from the SAME roster assignment the cards use — a
   *  DM's subject is its contact, so the same person is the same colour on
   *  their card and on every bar of theirs in any thread. A sender with no
   *  card (left the roster) falls back to their id's own preference. */
  def rows(snap: StateSnapshot, conv: Conversation, selfId: String, nowMs: Long,
      playingId: String, unsent: List[String],
      undelivered: List[String]): List[RowData] =
    val pal = rosterPairs(snap)
    var acc: List[RowData] = Nil
    // synthetic outbox rows, newest first: still-queued sends, then the
    // refused marker (the dropped send was older than anything still queued)
    val nq = outboxSending(unsent, conv)
    var qi = 0
    while qi < nq do
      acc = RowData("queued-" + qi, 0L, true, Palette.MINE, false,
        Delivery.QUEUED, "", "", "", false, false) :: acc
      qi += 1
    if convKeyed(undelivered, conv) then
      acc = RowData("refused", 0L, true, Palette.MINE, false,
        Delivery.REFUSED, "", "", "", false, false) :: acc
    var cur = conv.messages
    var going = true
    while going do
      cur match
        case m :: t =>
          acc = timelineRow(m, selfId, nowMs, playingId, pal) :: acc
          cur = t
        case Nil => going = false
    withStamps(ListOps.reverse(acc))

  def timelineRow(m: VoiceMessage, selfId: String, nowMs: Long,
      playingId: String, pal: List[HuePair]): RowData =
    val own = selfId != "" && m.sender.id == selfId
    val col = if own then Palette.MINE else colorOf(pal, m.sender.id)
    val unheard = !own && !m.isPlayed
    val delivery =
      if !own then Delivery.NONE
      else if m.playedByPeer then Delivery.PLAYED
      else Delivery.SERVER
    // the exact stamp only when the clock can vouch for it: a FUTURE
    // timestamp (the 1970-boot handset before the clock steps, and the
    // scripted harness's virtual clock against real server stamps) falls
    // back to the back-off label — the same clamp the age column has.
    val exact =
      if nowMs >= m.timestamp then Stamps.exact(m.timestamp)
      else Stamps.label(nowMs, m.timestamp)
    RowData(m.id, m.durationMs, own, col, unheard, delivery,
      Stamps.label(nowMs, m.timestamp), exact, Stamps.scrub(nowMs, m.timestamp),
      playingId != "" && m.id == playingId, m.isFavorite)

  /** apply the collapse over the built list (render order, newest first):
   *  consecutive identical labels keep only the first. */
  def withStamps(rs: List[RowData]): List[RowData] =
    val collapsed = Stamps.collapse(stampsOf(rs))
    var acc: List[RowData] = Nil
    var cur = rs
    var lab = collapsed
    var going = true
    while going do
      cur match
        case r :: t =>
          lab match
            case l :: lt =>
              acc = withStamp(r, l) :: acc
              lab = lt
            case Nil => acc = r :: acc
          cur = t
        case Nil => going = false
    ListOps.reverse(acc)

  def withStamp(r: RowData, stamp: String): RowData =
    RowData(r.key, r.durationMs, r.own, r.color, r.unheard, r.delivery,
      stamp, r.exactStamp, r.scrub, r.playing, r.favorite)

  def stampsOf(rs: List[RowData]): List[String] =
    var acc: List[String] = Nil
    var cur = rs
    var going = true
    while going do
      cur match
        case r :: t =>
          acc = r.stamp :: acc
          cur = t
        case Nil => going = false
    ListOps.reverse(acc)

  /** (subject id, hue) for every conversation. */
  def rosterPairs(snap: StateSnapshot): List[HuePair] =
    var subs: List[String] = Nil
    var cs = snap.conversations
    var g0 = true
    while g0 do
      cs match
        case c :: t =>
          subs = Palette.subjectOf(c.convType, c.hasContact,
            c.contact.user.id, c.roomId) :: subs
          cs = t
        case Nil => g0 = false
    val ordered = ListOps.reverse(subs)
    var cols = Palette.forRoster(ordered)
    var acc: List[HuePair] = Nil
    var ids = ordered
    var going = true
    while going do
      ids match
        case i :: t =>
          cols match
            case col :: ct =>
              acc = HuePair(i, col) :: acc
              cols = ct
            case Nil => ()
          ids = t
        case Nil => going = false
    ListOps.reverse(acc)

  def colorOf(pal: List[HuePair], id: String): scala.Int =
    var out = -1
    var cur = pal
    var going = true
    while going do
      cur match
        case h :: t =>
          if h.id == id then
            out = h.color
            going = false
          else cur = t
        case Nil => going = false
    if out < 0 then Palette.forUser(id) else out
