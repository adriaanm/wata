/** Native thread geometry preserves duration bars without inheriting a panel. */
case class PhoneThreadFrame(show: Boolean, title: String, room: String,
  rows: List[Present.RowData], playingId: String, active: Boolean, paused: Boolean,
  positionMs: Long, durationMs: Long, transmitting: Boolean, recording: Boolean, level: Int,
  status: String, nowMs: Long)
case class PhoneThreadAction(room: String, key: String, back: Boolean, operation: Int)
case class PhoneNativeRow(key: String, root: go.uikit.UIView, content: go.uikit.UIView, more: go.uikit.UIView,
  action: go.uikit.UIView, progress: go.uikit.UIView, progressWidth: Double,
  progressX: Double, progressY: Double, duration: String, value: String)
case class PhoneThreadUI(root: go.uikit.UIView, scroll: go.uikit.UIView,
  target: go.iosui.ActionTarget, title: go.uikit.UIView, back: go.uikit.UIView,
  talk: go.uikit.UIView, meter: go.uikit.UIView, status: go.uikit.UIView,
  feedback: go.uikit.UIImpactFeedbackGenerator, rows: List[PhoneNativeRow],
  frame: PhoneThreadFrame, width: Double, height: Double, scale: Double)

object PhoneThread:
  import PhoneUI.{rect, label}
  // WORKAROUND [WATA-IOS-MODULE-INIT-CALL-CYCLE]: keep this constructor
  // inline until calling the pure empty() helper here avoids a Go init cycle.
  private val pending: sgo.Atomic[PhoneThreadFrame] = sgo.atomic(
    PhoneThreadFrame(false, "", "", Nil, "", false, false, 0L, 0L, false, false, 0, "", 0L))
  private val mounted: sgo.Atomic[Option[PhoneThreadUI]] = sgo.atomic(None)
  private val actions: sgo.Chan[PhoneThreadAction] = sgo.makeChan[PhoneThreadAction](32)
  private val talkWanted: sgo.Atomic[Boolean] = sgo.atomic(false)
  private val talkSent: sgo.Atomic[Boolean] = sgo.atomic(false)
  private val finishing: sgo.Atomic[Boolean] = sgo.atomic(false)
  // WORKAROUND [WATA-IOS-NATIVE-ACTION-CALLBACK]: registered trampoline
  // until native func(int) projection compiles directly.
  val eventCb: go.Uintptr = go.callback((tag: Int) => PhoneThread.event(tag))
  val applyCb: go.Uintptr = go.callback(() => PhoneThread.applyFrame())

  def empty(): PhoneThreadFrame =
    PhoneThreadFrame(false, "", "", Nil, "", false, false, 0L, 0L, false, false, 0, "", 0L)

  def submit(frame: PhoneThreadFrame): Unit =
    pending.set(frame)
    go.iosui.onMain(applyCb)

  def nextAction(): Option[PhoneThreadAction] = actions.tryReceive()

  /** The latest desired hold state cannot lose a release to a full queue. */
  def talkEdge(): Int =
    val wanted = talkWanted.get()
    if wanted == talkSent.get() then 0
    else
      talkSent.set(wanted)
      if wanted then
        finishing.set(true)
        1
      else -1

  def recordingDone(): Unit =
    finishing.set(false)
    talkWanted.set(false)
  def busyRecording(): Boolean = finishing.get()

  def event(tag: Int): Unit =
    go.iosui.assertMainThread()
    if tag == 2 then talkWanted.set(true)
    else if tag == -2 then talkWanted.set(false)
    else mounted.get() match
      case m: Some[PhoneThreadUI] =>
        val f = m.value.frame
        if !f.recording && !talkWanted.get() && !finishing.get() then
          if tag == 1 then
            val queued = actions.trySend(PhoneThreadAction("", "", true, 0))
          else if tag >= 100000 then
            bindingNamed(menuBindings.get().values, tag) match
              case b: Some[MenuBinding] =>
                val queued = actions.trySend(PhoneThreadAction(b.value.room, b.value.key, false, b.value.operation))
              case None => ()
          else if tag >= 100 then
            rowAt(f.rows, tag - 100) match
              case r: Some[Present.RowData] =>
                val queued = actions.trySend(PhoneThreadAction(f.room, r.value.key, false, 0))
              case None => ()
      case None => ()

  def probeRoot(): Option[go.uikit.UIView] = mounted.get() match
    case m: Some[PhoneThreadUI] => Some(m.value.root)
    case None => None

  def create(): PhoneThreadUI =
    val b = go.iosshell.containerBounds()
    val root = go.uikit.getUIViewClass().alloc().initWithFrame(b)
    root.setBackgroundColor(IosStage.color(Color.black))
    val target = go.iosui.newActionTarget("Thread", eventCb)
    val scroll = go.iosui.allocScrollAsView().initWithFrame(b)
    go.iosui.asScroll(scroll).setAlwaysBounceVertical(true)
    root.addSubview(scroll)
    go.iosui.releaseView(scroll)
    val title = go.iosui.allocLabelAsView().initWithFrame(b)
    root.addSubview(title)
    go.iosui.releaseView(title)
    val back = go.iosui.allocButtonAsView().initWithFrame(b)
    go.iosui.addClick(back, target, 1)
    root.addSubview(back)
    go.iosui.releaseView(back)
    val talk = go.iosui.allocPressButtonAsView(target).initWithFrame(b)
    go.iosui.addPressEdges(talk, target, 2)
    talk.setBackgroundColor(IosStage.color(Color.white))
    go.iosui.setCornerRadius(talk, 16.0)
    root.addSubview(talk)
    go.iosui.releaseView(talk)
    val meter = go.uikit.getUIViewClass().alloc().initWithFrame(rect(16.0, 0.0, 0.0, 4.0))
    meter.setBackgroundColor(IosStage.color(Palette.FAMILY))
    root.addSubview(meter)
    go.iosui.releaseView(meter)
    val status = go.iosui.allocLabelAsView().initWithFrame(b)
    root.addSubview(status)
    go.iosui.releaseView(status)
    val feedback = go.uikit.getUIImpactFeedbackGeneratorClass().alloc()
      .initWithStyle(go.uikit.impactStyleLight)
    go.iosshell.adoptRoot(root)
    PhoneThreadUI(root, scroll, target, title, back, talk, meter, status,
      feedback, Nil, empty(), 0.0, 0.0, 0.0)

  def applyFrame(): Unit =
    go.iosui.assertMainThread()
    val f = pending.get()
    var ui = mounted.get() match
      case m: Some[PhoneThreadUI] => m.value
      case None => create()
    ui.root.setHidden(!f.show)
    if f.show then
      val b = go.iosshell.containerBounds()
      val scale = go.uikit.getUIFontMetricsClass()
        .metricsForTextStyle("UICTFontTextStyleBody").scaledValueForValue(1.0)
      if ui.width != b.size.width || ui.height != b.size.height || ui.scale != scale ||
          ui.frame.title != f.title || ui.frame.status != f.status || !sameRows(ui.frame.rows, f.rows) then
        ui = render(ui, f, b, scale)
      updateLive(ui, f)
      if f.transmitting && !ui.frame.transmitting then ui.feedback.impactOccurred()
    mounted.set(Some(PhoneThreadUI(ui.root, ui.scroll, ui.target, ui.title,
      ui.back, ui.talk, ui.meter, ui.status, ui.feedback, ui.rows, f,
      ui.width, ui.height, ui.scale)))
    if f.show && go.sys.getenv("WATA_IOS_SMOKE_THREAD") == "1" then smokeStep(ui, f)

  def setLabel(v: go.uikit.UIView, text: String, points: Double,
      weight: Double, style: String, color: Int, width: Double): Double =
    val l = go.iosui.asLabel(v)
    l.setText(text)
    l.setTextColor(IosStage.color(color))
    l.setNumberOfLines(0)
    l.setFont(go.uikit.getUIFontMetricsClass().metricsForTextStyle(style)
      .scaledFontForFont(go.uikit.getUIFontClass().systemFontOfSizeWeight(points, weight)))
    v.sizeThatFits(go.uikit.CGSize(width, 100000.0)).height

  def setButton(v: go.uikit.UIView, text: String, width: Double, color: Int): Double =
    val b = go.iosui.asButton(v)
    b.setTitleForState(text, go.uikit.controlStateNormal)
    val l = b.titleLabel()
    l.setNumberOfLines(0)
    b.setTitleColorForState(IosStage.color(color), go.uikit.controlStateNormal)
    l.setFont(go.uikit.getUIFontMetricsClass().metricsForTextStyle("UICTFontTextStyleHeadline")
      .scaledFontForFont(go.uikit.getUIFontClass().systemFontOfSizeWeight(17.0, 0.6)))
    v.setFrame(rect(0.0, 0.0, width, 1000.0))
    go.iosui.buttonTitleAsView(v).sizeThatFits(go.uikit.CGSize(width, 100000.0)).height

  def render(ui: PhoneThreadUI, f: PhoneThreadFrame, b: go.uikit.CGRect,
      scale: Double): PhoneThreadUI =
    var old = ui.rows
    var clearing = true
    while clearing do
      old match
        case h :: t =>
          h.root.removeFromSuperview()
          old = t
        case Nil => clearing = false
    val w = b.size.width
    val h = b.size.height
    ui.root.setFrame(b)
    val backW = if 112.0 * scale > w - 32.0 then w - 32.0 else 112.0 * scale
    val backH = setButton(ui.back, "Back", backW, Color.white)
    ui.back.setFrame(rect(16.0, 4.0, backW, backH + 12.0))
    val titleH = setLabel(ui.title, f.title, 28.0, 0.7,
      "UICTFontTextStyleTitle1", Color.white, w - 32.0)
    ui.title.setFrame(rect(16.0, backH + 24.0, w - 32.0, titleH))
    val talkH = setButton(ui.talk, "Hold to talk", w - 64.0, Color.black) + 24.0
    ui.talk.setFrame(rect(16.0, h - talkH - 12.0, w - 32.0, talkH))
    val statusH = setLabel(ui.status, f.status, 13.0, 0.0,
      "UICTFontTextStyleFootnote", Color.white, w - 32.0)
    ui.status.setFrame(rect(16.0, h - talkH - 28.0 - statusH, w - 32.0, statusH))
    val top = backH + titleH + 40.0
    var scrollH = h - talkH - statusH - top - 48.0
    if scrollH < 0.0 then scrollH = 0.0
    ui.scroll.setFrame(rect(0.0, top, w, scrollH))
    val longest = maxDuration(f.rows)
    var y = 12.0
    var rows: List[PhoneNativeRow] = Nil
    var cur = f.rows
    var index = 0
    var going = true
    while going do
      cur match
        case r :: t =>
          val synthetic = r.delivery == Delivery.QUEUED || r.delivery == Delivery.REFUSED
          val outer = go.uikit.getUIViewClass().alloc().initWithFrame(rect(0.0, y, w, 1.0))
          val row =
            if synthetic then go.uikit.getUIViewClass().alloc().initWithFrame(rect(0.0, 0.0, w, 1.0))
            else go.iosui.allocActionView(ui.target).initWithFrame(rect(0.0, 0.0, w, 1.0))
          var stamp = r.stamp
          if r.playing && r.exactStamp != "" then stamp = r.exactStamp
          if r.favorite then stamp = stamp + "  Favourite"
          val stampH = label(row, stamp, 16.0, 0.0, w - 32.0,
            12.0, 0.0, "UICTFontTextStyleCaption1", Color.white)
          var barW = (w - 64.0) * r.durationMs.toDouble / longest.toDouble
          if barW < 40.0 then barW = 40.0
          val barX = if r.own then w - 16.0 - barW else 16.0
          val barY = stampH + 8.0
          val bar = go.uikit.getUIViewClass().alloc().initWithFrame(rect(barX, barY, barW, 18.0))
          bar.setBackgroundColor(IosStage.colorA(r.color, if r.unheard || r.own then 255 else 85))
          go.iosui.setCornerRadius(bar, 3.0)
          row.addSubview(bar)
          go.iosui.releaseView(bar)
          if r.unheard then
            val cap = go.uikit.getUIViewClass().alloc().initWithFrame(rect(barX, barY, 4.0, 18.0))
            cap.setBackgroundColor(IosStage.color(0xffe0))
            row.addSubview(cap)
            go.iosui.releaseView(cap)
          deliveryDot(row, w - 11.0, barY + 1.0, Delivery.slotOne(r.delivery))
          deliveryDot(row, w - 11.0, barY + 11.0, Delivery.slotTwo(r.delivery))
          val actionW = if synthetic then w - 32.0 else w - 96.0
          val action = go.iosui.allocLabelAsView().initWithFrame(rect(16.0, barY + 26.0, actionW, 1.0))
          val duration = WataLogic.durStr(r.durationMs)
          val text = if synthetic then deliveryText(r.delivery) else "Play " + duration
          val actionH = setLabel(action, text, 15.0, 0.6,
            "UICTFontTextStyleSubhead", Color.white, actionW)
          action.setFrame(rect(16.0, barY + 26.0, actionW, actionH))
          go.iosui.setLabelAlignment(action, if r.own then 2 else 0)
          row.addSubview(action)
          go.iosui.releaseView(action)
          val progressY = barY + 20.0
          val progress = go.uikit.getUIViewClass().alloc().initWithFrame(rect(barX, progressY, 0.0, 2.0))
          progress.setBackgroundColor(IosStage.color(Color.white))
          row.addSubview(progress)
          go.iosui.releaseView(progress)
          val moreH = if actionH + 10.0 < 44.0 then 44.0 else actionH + 10.0
          val footerH = if !synthetic && actionH + 40.0 < moreH + 24.0 then moreH + 24.0 else actionH + 40.0
          val rowH = barY + footerH
          row.setFrame(rect(0.0, 0.0, w, rowH))
          outer.setFrame(rect(0.0, y, w, rowH))
          val ax = go.iosui.asObject(row)
          ax.setIsAccessibilityElement(true)
          ax.setAccessibilityLabel(if r.own then "Your voice message" else "Received voice message")
          val value = duration + ", " + stamp + ", " + deliveryText(r.delivery) +
            (if r.unheard then ", unheard" else "")
          ax.setAccessibilityValue(value)
          if !synthetic then go.iosui.addTap(row, ui.target, 100 + index)
          outer.addSubview(row)
          go.iosui.releaseView(row)
          val more = go.iosui.allocButtonAsView().initWithFrame(rect(w - 68.0, barY + 18.0, 52.0, moreH))
          val moreFontH = setButton(more, "…", 52.0, Color.white)
          more.setFrame(rect(w - 68.0, barY + 18.0, 52.0, moreH))
          more.setHidden(synthetic)
          if !synthetic then
            val favourite = go.iosui.MenuItem(if r.favorite then "Unfavourite" else "Favourite",
              menuTag(f.room, r.key, 1), false)
            val delete = go.iosui.MenuItem("Delete", menuTag(f.room, r.key, 2), true)
            go.iosui.setActionMenuPair(more, eventCb, favourite, delete)
            go.iosui.asObject(more).setAccessibilityLabel("Message actions")
          outer.addSubview(more)
          go.iosui.releaseView(more)
          ui.scroll.addSubview(outer)
          go.iosui.releaseView(outer)
          rows = PhoneNativeRow(r.key, outer, row, more, action, progress, barW, barX, progressY, duration, value) :: rows
          y += rowH + 12.0
          index += 1
          cur = t
        case Nil => going = false
    go.iosui.asScroll(ui.scroll).setContentSize(go.uikit.CGSize(w, y + 12.0))
    println("native thread rows=" + index + " content-height=" + y)
    PhoneThreadUI(ui.root, ui.scroll, ui.target, ui.title, ui.back, ui.talk,
      ui.meter, ui.status, ui.feedback, rows, ui.frame, w, h, scale)

  def updateLive(ui: PhoneThreadUI, f: PhoneThreadFrame): Unit =
    go.iosui.asButton(ui.talk).setTitleForState(
      if f.transmitting then "Talking…"
      else if talkWanted.get() then "Starting…"
      else if f.recording then "Finishing…"
      else "Hold to talk", go.uikit.controlStateNormal)
    go.iosui.setControlSelected(ui.talk, talkWanted.get())
    val ax = go.iosui.asObject(ui.talk)
    ax.setAccessibilityLabel("Talk to " + f.title)
    ax.setAccessibilityHint("Double tap to start or stop talking")
    ax.setAccessibilityValue(if f.transmitting then "Recording"
      else if talkWanted.get() then "Waiting for transmission"
      else if f.recording then "Finishing recording" else "Ready")
    val talkFrame = ui.talk.frame()
    val level = if f.transmitting then f.level.toDouble / 32.0 else 0.0
    ui.meter.setFrame(rect(16.0, talkFrame.origin.y - 8.0, (ui.width - 32.0) * level, 4.0))
    var cur = ui.rows
    var going = true
    while going do
      cur match
        case r :: t =>
          val playing = r.key == f.playingId
          if playing then
            val verb = if !f.active then "Loading" else if f.paused then "Resume" else "Pause"
            go.iosui.asLabel(r.action).setText(verb + " " + r.duration)
            go.iosui.asObject(r.content).setAccessibilityValue(r.value + ", " + verb +
              ", " + WataLogic.durStr(f.positionMs))
            go.iosui.asObject(r.content).setAccessibilityHint("Double tap to " +
              (if f.paused then "resume" else "pause"))
            val fraction = if f.durationMs <= 0L then 0.0 else f.positionMs.toDouble / f.durationMs.toDouble
            r.progress.setFrame(rect(r.progressX, r.progressY, r.progressWidth * fraction, 2.0))
          cur = t
        case Nil => going = false

  def deliveryDot(parent: go.uikit.UIView, x: Double, y: Double, slot: Int): Unit =
    if slot != Delivery.SLOT_NONE then
      val dot = go.uikit.getUIViewClass().alloc().initWithFrame(rect(x, y, 6.0, 6.0))
      val color = if slot == Delivery.SLOT_GREEN then 0x07e0
        else if slot == Delivery.SLOT_RED then 0xf800 else Color.midGray
      dot.setBackgroundColor(IosStage.color(color))
      go.iosui.setCornerRadius(dot, 3.0)
      if slot == Delivery.SLOT_RING then
        val hole = go.uikit.getUIViewClass().alloc().initWithFrame(rect(1.5, 1.5, 3.0, 3.0))
        hole.setBackgroundColor(IosStage.color(Color.black))
        go.iosui.setCornerRadius(hole, 1.5)
        dot.addSubview(hole)
        go.iosui.releaseView(hole)
      parent.addSubview(dot)
      go.iosui.releaseView(dot)

  def deliveryText(state: Int): String =
    if state == Delivery.QUEUED then "Queued"
    else if state == Delivery.REFUSED then "Not delivered"
    else if state == Delivery.PLAYED then "Heard"
    else if state == Delivery.SERVER then "Sent"
    else "Received"

  def maxDuration(rs: List[Present.RowData]): Long =
    var longest = 1L
    var cur = rs
    var going = true
    while going do
      cur match
        case h :: t =>
          if h.durationMs > longest then longest = h.durationMs
          cur = t
        case Nil => going = false
    longest

  def rowAt(rs: List[Present.RowData], n: Int): Option[Present.RowData] = rs match
    case h :: t => if n == 0 then Some(h) else rowAt(t, n - 1)
    case Nil => None

  def sameRows(a: List[Present.RowData], b: List[Present.RowData]): Boolean = a match
    case h :: t => b match
      case k :: u =>
        h.key == k.key && h.durationMs == k.durationMs && h.own == k.own &&
          h.color == k.color && h.unheard == k.unheard && h.delivery == k.delivery &&
          h.stamp == k.stamp && h.exactStamp == k.exactStamp && h.playing == k.playing &&
          h.favorite == k.favorite && sameRows(t, u)
      case Nil => false
    case Nil => b match
      case Nil => true
      case _ => false

  def fixtureRows(playing: Boolean): List[Present.RowData] =
    Present.RowData("incoming", 1000L, false, Palette.FAMILY, true, Delivery.NONE,
      "Today", "12:34", "", playing, false) ::
    Present.RowData("own", 4000L, true, Palette.MINE, false, Delivery.PLAYED,
      "Yesterday", "", "", false, true) ::
    Present.RowData("heard", 2000L, false, 0x07e0, false, Delivery.NONE,
      "", "", "", false, false) ::
    Present.RowData("queued-0", 0L, true, Palette.MINE, false, Delivery.QUEUED,
      "", "", "", false, false) :: Nil

  def nativeRow(rs: List[PhoneNativeRow], key: String): Option[PhoneNativeRow] = rs match
    case h :: t => if h.key == key then Some(h) else nativeRow(t, key)
    case Nil => None

  def test(): Unit =
    val constructionPool = go.iosui.poolPush()
    pending.set(PhoneThreadFrame(true, "Family", "!family:test", fixtureRows(false),
      "", false, false, 0L, 0L, false, false, 0, "", 1L))
    applyFrame()
    go.iosui.poolPop(constructionPool)
    mounted.get() match
      case m: Some[PhoneThreadUI] =>
        val ui = m.value
        InterpTest.check(go.iosui.viewClassName(ui.scroll) == "UIScrollView", "native thread scroll")
        checkRows(ui)
        checkMenuLifetime(ui)
        go.iosui.sendControlEvent(ui.back, 1)
        nextAction() match
          case a: Some[PhoneThreadAction] => InterpTest.check(a.value.back, "native back action")
          case None => InterpTest.fail("native back did not dispatch")
        go.iosui.sendControlEvent(ui.talk, 0)
        InterpTest.check(talkEdge() == 1, "native talk press edge")
        go.iosui.sendControlEvent(ui.back, 1)
        InterpTest.check(nextAction().isEmpty, "recording holds its conversation target")
        go.iosui.sendControlEvent(ui.talk, 2)
        InterpTest.check(talkEdge() == -1, "native talk cancellation releases")
        recordingDone()
        val started = go.iosui.asObject(ui.talk).accessibilityActivate()
        InterpTest.check(started && talkEdge() == 1, "accessible talk start edge")
        val ended = go.iosui.asObject(ui.talk).accessibilityActivate()
        InterpTest.check(ended && talkEdge() == -1, "accessible talk stop edge")
        recordingDone()
      case None => InterpTest.fail("native thread not mounted")
    pending.set(PhoneThreadFrame(true, "Family", "!family:test", fixtureRows(true),
      "incoming", true, false, 250L, 1000L, false, false, 0, "", 2L))
    applyFrame()
    val before = mounted.get()
    pending.set(PhoneThreadFrame(true, "Family", "!family:test", fixtureRows(true),
      "incoming", true, true, 500L, 1000L, false, false, 0, "", 3L))
    applyFrame()
    mounted.get() match
      case m: Some[PhoneThreadUI] =>
        nativeRow(m.value.rows, "incoming") match
          case r: Some[PhoneNativeRow] =>
            InterpTest.check(go.iosui.asLabel(r.value.action).text() == "Resume 0:01", "native pause affordance")
            InterpTest.check(r.value.progress.frame().size.width == r.value.progressWidth / 2.0,
              "native progress uses measured position")
            before match
              case old: Some[PhoneThreadUI] => nativeRow(old.value.rows, "incoming") match
                case prior: Some[PhoneNativeRow] =>
                  InterpTest.check(go.iosui.sameView(prior.value.root, r.value.root), "progress retains native rows")
                case None => InterpTest.fail("missing prior native row")
              case None => InterpTest.fail("missing prior native thread")
          case None => InterpTest.fail("missing playing native row")
      case None => InterpTest.fail("missing paused native thread")
    pending.set(PhoneThreadFrame(true, "Family", "!family:test", fixtureRows(false),
      "", false, false, 0L, 0L, false, false, 0, "", 4L))
    applyFrame()

  def checkRows(ui: PhoneThreadUI): Unit =
    nativeRow(ui.rows, "incoming") match
      case r: Some[PhoneNativeRow] =>
        val bar = go.iosui.subviewAt(r.value.content, 1)
        InterpTest.check(bar.frame().origin.x == 16.0, "received native bar grows from left")
        InterpTest.check(go.iosui.renderPixel(r.value.root,
          bar.frame().origin.x.toInt + 1, bar.frame().origin.y.toInt + 1) == 0xffff00,
          "unheard native bar has yellow cap")
        go.iosui.invokeTap(r.value.content, ui.target)
        nextAction() match
          case a: Some[PhoneThreadAction] =>
            InterpTest.check(a.value.room == "!family:test" && a.value.key == "incoming", "native row tap retains message identity")
          case None => InterpTest.fail("native row tap did not dispatch")
        nativeRow(ui.rows, "own") match
          case own: Some[PhoneNativeRow] =>
            val ownBar = go.iosui.subviewAt(own.value.content, 1)
            InterpTest.check(ownBar.frame().size.width == bar.frame().size.width * 4.0,
              "native bar lengths follow duration")
            InterpTest.check(ownBar.frame().origin.x + ownBar.frame().size.width == ui.width - 16.0,
              "own native bar grows from right")
            InterpTest.check(go.iosui.asObject(own.value.content).accessibilityValue() ==
              "0:04, Yesterday  Favourite, Heard", "native delivery/favorite/stamp labels")
          case None => InterpTest.fail("missing own native row")
      case None => InterpTest.fail("missing received native row")

  def checkMenuLifetime(ui: PhoneThreadUI): Unit = nativeRow(ui.rows, "incoming") match
    case r: Some[PhoneNativeRow] =>
      InterpTest.check(go.iosui.menuActionTitle(r.value.more, 0) == "Favourite" &&
        go.iosui.menuActionTitle(r.value.more, 1) == "Delete", "native menu titles")
      InterpTest.check(!r.value.more.isDescendantOfView(r.value.content) &&
        go.iosui.sameView(r.value.more.superview(), r.value.root),
        "menu control is outside the row tap hierarchy")
      go.iosui.invokeMenuAction(r.value.more, 0)
      nextAction() match
        case a: Some[PhoneThreadAction] => InterpTest.check(a.value.operation == 1 &&
          a.value.key == "incoming", "native favourite action identity")
        case None => InterpTest.fail("native favourite action did not dispatch")
      InterpTest.check(nextAction().isEmpty, "menu action does not also play the row")
      val saved = r.value.more
      go.iosui.retainView(saved)
      val shifted = Present.RowData("new-arrival", 500L, false, Palette.FAMILY, true,
        Delivery.NONE, "Now", "", "", false, false) :: fixtureRows(false)
      pending.set(PhoneThreadFrame(true, "Family", "!family:test", shifted,
        "", false, false, 0L, 0L, false, false, 0, "", 1L))
      applyFrame()
      go.iosui.invokeMenuAction(saved, 1)
      nextAction() match
        case a: Some[PhoneThreadAction] => InterpTest.check(a.value.operation == 2 &&
          a.value.key == "incoming" && a.value.room == "!family:test",
          "retained menu targets its original message after row reorder")
        case None => InterpTest.fail("retained native menu lost its handler")
      go.iosui.releaseView(saved)
      pending.set(PhoneThreadFrame(true, "Family", "!family:test", fixtureRows(false),
        "", false, false, 0L, 0L, false, false, 0, "", 1L))
      applyFrame()
    case None => InterpTest.fail("missing native row menu")

  private case class Smoke(phase: Int, at: Long, key: String)
  private val smoke: sgo.Atomic[Smoke] = sgo.atomic(Smoke(0, 0L, ""))

  def tapNative(ui: PhoneThreadUI, key: String): Unit = nativeRow(ui.rows, key) match
    case r: Some[PhoneNativeRow] => go.iosui.invokeTap(r.value.content, ui.target)
    case None => ()

  def dataNamed(rs: List[Present.RowData], key: String): Option[Present.RowData] = rs match
    case h :: t => if h.key == key then Some(h) else dataNamed(t, key)
    case Nil => None

  /** The live harness drives installed native actions, then waits for model
   *  evidence from the real codec, runtime and server sync before advancing. */
  def smokeStep(ui: PhoneThreadUI, f: PhoneThreadFrame): Unit =
    val s = smoke.get()
    if s.phase == 0 then
      f.rows match
        case h :: t =>
          if h.delivery != Delivery.QUEUED && h.delivery != Delivery.REFUSED then
            tapNative(ui, h.key)
            smoke.set(Smoke(1, f.nowMs, h.key))
        case Nil => ()
    else if s.phase == 1 && f.active && f.playingId == s.key && f.positionMs >= 100L then
      tapNative(ui, s.key)
      smoke.set(Smoke(2, f.nowMs, s.key))
    else if s.phase == 2 && f.paused && f.nowMs - s.at >= 120L then
      println("native thread paused key=" + s.key)
      tapNative(ui, s.key)
      smoke.set(Smoke(3, f.nowMs, s.key))
    else if s.phase == 3 && f.active && !f.paused && f.positionMs > 250L then
      println("native thread resumed key=" + s.key)
      smoke.set(Smoke(4, f.nowMs, s.key))
    else if s.phase == 4 && f.playingId == "" then
      dataNamed(f.rows, s.key) match
        case r: Some[Present.RowData] =>
          if !r.value.unheard then
            println("native thread receipt confirmed key=" + s.key)
            go.iosui.sendControlEvent(ui.talk, 0)
            smoke.set(Smoke(5, f.nowMs, s.key))
        case None => ()
    else if s.phase == 5 && f.transmitting && f.level > 0 && f.nowMs - s.at >= 600L then
      println("native thread recording level=" + f.level)
      go.iosui.sendControlEvent(ui.talk, 2)
      smoke.set(Smoke(6, f.nowMs, s.key))
    else if s.phase == 6 && f.status == "Sent" then
      firstOwn(f.rows) match
        case own: Some[Present.RowData] => nativeRow(ui.rows, own.value.key) match
          case row: Some[PhoneNativeRow] =>
            println("native thread record-send done")
            go.iosui.invokeMenuAction(row.value.more, 0)
            smoke.set(Smoke(7, f.nowMs, own.value.key))
          case None => ()
        case None => ()
    else if s.phase == 7 then
      dataNamed(f.rows, s.key) match
        case r: Some[Present.RowData] =>
          if r.value.favorite then
            nativeRow(ui.rows, s.key) match
              case row: Some[PhoneNativeRow] =>
                if go.iosui.menuActionTitle(row.value.more, 0) == "Unfavourite" then
                  println("native thread favourite confirmed key=" + s.key)
                  go.iosui.invokeMenuAction(row.value.more, 1)
                  smoke.set(Smoke(8, f.nowMs, s.key))
              case None => ()
        case None => ()
    else if s.phase == 8 then
      dataNamed(f.rows, s.key) match
        case None =>
          println("native thread delete confirmed key=" + s.key)
          println("native thread message-actions done")
          smoke.set(Smoke(9, f.nowMs, s.key))
        case _ => ()

  private case class MenuBinding(tag: Int, room: String, key: String, operation: Int)
  private case class MenuBindings(next: Int, values: List[MenuBinding])
  private val menuBindings: sgo.Atomic[MenuBindings] = sgo.atomic(MenuBindings(100000, Nil))

  /** Menu callbacks can outlive a row rebuild. Their tags name immutable
   *  room/event identities, never the row's current index. */
  def menuTag(room: String, key: String, operation: Int): Int =
    val current = menuBindings.get()
    bindingFor(current.values, room, key, operation) match
      case b: Some[MenuBinding] => b.value.tag
      case None =>
        val tag = current.next + 1
        menuBindings.set(MenuBindings(tag,
          MenuBinding(tag, room, key, operation) :: keepBindings(current.values, 2047)))
        tag

  private def bindingFor(bs: List[MenuBinding], room: String, key: String,
      operation: Int): Option[MenuBinding] = bs match
    case h :: t =>
      if h.room == room && h.key == key && h.operation == operation then Some(h)
      else bindingFor(t, room, key, operation)
    case Nil => None

  private def bindingNamed(bs: List[MenuBinding], tag: Int): Option[MenuBinding] = bs match
    case h :: t => if h.tag == tag then Some(h) else bindingNamed(t, tag)
    case Nil => None

  private def keepBindings(bs: List[MenuBinding], count: Int): List[MenuBinding] =
    if count <= 0 then Nil
    else bs match
      case h :: t => h :: keepBindings(t, count - 1)
      case Nil => Nil

  def firstOwn(rs: List[Present.RowData]): Option[Present.RowData] = rs match
    case h :: t =>
      if h.own && h.delivery != Delivery.QUEUED && h.delivery != Delivery.REFUSED then Some(h)
      else firstOwn(t)
    case Nil => None
