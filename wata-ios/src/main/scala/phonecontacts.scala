/** Native contacts own UIKit geometry; Present owns every card's content.
 *  Only applyFrame and its helpers touch views, on the main queue. */
case class PhoneContactsFrame(show: Boolean, cards: List[Present.CardData])
case class PhoneContactsUI(root: go.uikit.UIView, scroll: go.uikit.UIView,
  target: go.iosui.ActionTarget, rows: List[go.uikit.UIView],
  cards: List[Present.CardData], width: Double, height: Double, textScale: Double)

object PhoneContacts:
  private val pending: sgo.Atomic[PhoneContactsFrame] =
    sgo.atomic(PhoneContactsFrame(false, Nil))
  private val mounted: sgo.Atomic[Option[PhoneContactsUI]] = sgo.atomic(None)
  private val smokeTapped: sgo.Atomic[Boolean] = sgo.atomic(false)
  private val opened: sgo.Atomic[String] = sgo.atomic("")
  // WORKAROUND [WATA-IOS-NATIVE-ACTION-CALLBACK]: use the supported
  // trampoline ABI until the native func(int) callback projection compiles.
  val tapCb: go.Uintptr = go.callback((i: Int) => PhoneContacts.tapped(i))
  val applyCb: go.Uintptr = go.callback(() => PhoneContacts.applyFrame())

  def submit(show: Boolean, cards: List[Present.CardData]): Unit =
    pending.set(PhoneContactsFrame(show, cards))
    go.iosui.onMain(applyCb)

  def takeOpen(): String = opened.getAndSet("")

  def probeRoot(): Option[go.uikit.UIView] = mounted.get() match
    case m: Some[PhoneContactsUI] => Some(m.value.root)
    case None => None

  def tapped(index: Int): Unit = mounted.get() match
    case m: Some[PhoneContactsUI] =>
      var cur = m.value.cards
      var i = 0
      var going = true
      while going do
        cur match
          case h :: t =>
            if i == index then
              opened.set(h.key)
              going = false
            else
              i += 1
              cur = t
          case Nil => going = false
    case None => ()

  def rect(x: Double, y: Double, w: Double, h: Double): go.uikit.CGRect =
    go.uikit.CGRect(go.uikit.CGPoint(x, y), go.uikit.CGSize(w, h))

  def create(): PhoneContactsUI =
    val b = go.iosshell.containerBounds()
    val root = go.uikit.getUIViewClass().alloc().initWithFrame(b)
    root.setBackgroundColor(IosStage.color(Color.black))
    val scroll = go.iosui.allocScrollAsView().initWithFrame(b)
    go.iosui.asScroll(scroll).setAlwaysBounceVertical(true)
    root.addSubview(scroll)
    go.iosui.releaseView(scroll)
    go.iosshell.adoptRoot(root)
    val target = go.iosui.newActionTarget("Contacts", tapCb)
    PhoneContactsUI(root, scroll, target, Nil, Nil, 0.0, 0.0, 0.0)

  def applyFrame(): Unit =
    go.iosui.assertMainThread()
    val frame = pending.get()
    var ui = mounted.get() match
      case m: Some[PhoneContactsUI] => m.value
      case None => create()
    ui.root.setHidden(!frame.show)
    if frame.show then
      val b = go.iosshell.containerBounds()
      val scale = go.uikit.getUIFontMetricsClass()
        .metricsForTextStyle("UICTFontTextStyleBody").scaledValueForValue(1.0)
      if !sameCards(ui.cards, frame.cards) || ui.width != b.size.width ||
          ui.height != b.size.height || ui.textScale != scale then
        ui = render(ui, frame.cards, b, scale)
    mounted.set(Some(ui))
    if frame.show && go.sys.getenv("WATA_IOS_SMOKE_TAP") == "1" && !smokeTapped.get() then
      var cards = frame.cards
      var i = 0
      var looking = true
      while looking do
        cards match
          case h :: t =>
            if h.unheard > 0 then
              smokeTapped.set(true)
              rowAt(ui, i) match
                case row: Some[go.uikit.UIView] => go.iosui.invokeTap(row.value, ui.target)
                case None => ()
              println("native contacts tap key=" + h.key)
              looking = false
            else
              i += 1
              cards = t
          case Nil => looking = false

  /** Measure wrapped labels after scaling the system font, so accessibility
   *  sizes grow both card heights and the scrollable content. */
  def label(parent: go.uikit.UIView, text: String, x: Double, y: Double,
      width: Double, points: Double, weight: Double, style: String,
      color: Int): Double =
    val v = go.iosui.allocLabelAsView().initWithFrame(rect(x, y, width, 1.0))
    val l = go.iosui.asLabel(v)
    l.setText(text)
    l.setNumberOfLines(0)
    l.setTextColor(IosStage.colorA(color, if weight < 0.5 then 180 else 255))
    val font = go.uikit.getUIFontClass().systemFontOfSizeWeight(points, weight)
    l.setFont(go.uikit.getUIFontMetricsClass().metricsForTextStyle(style).scaledFontForFont(font))
    val size = v.sizeThatFits(go.uikit.CGSize(width, 100000.0))
    v.setFrame(rect(x, y, width, size.height))
    parent.addSubview(v)
    go.iosui.releaseView(v)
    size.height

  def render(ui: PhoneContactsUI, cards: List[Present.CardData],
      bounds: go.uikit.CGRect, scale: Double): PhoneContactsUI =
    var old = ui.rows
    var clearing = true
    while clearing do
      old match
        case h :: t =>
          h.removeFromSuperview()
          old = t
        case Nil => clearing = false
    ui.root.setFrame(bounds)
    ui.scroll.setFrame(bounds)
    val width = bounds.size.width
    var y = 20.0
    var views: List[go.uikit.UIView] = Nil
    val heading = go.uikit.getUIViewClass().alloc().initWithFrame(rect(20.0, y, width - 40.0, 100.0))
    val hh = label(heading, "Wata", 0.0, 0.0, width - 40.0, 34.0, 0.7,
      "UICTFontTextStyleLargeTitle", Color.white)
    heading.setFrame(rect(20.0, y, width - 40.0, hh))
    ui.scroll.addSubview(heading)
    go.iosui.releaseView(heading)
    views = heading :: views
    y += hh + 24.0
    var cur = cards
    var index = 0
    var going = true
    while going do
      cur match
        case card :: tail =>
          val row = go.iosui.allocActionView(ui.target).initWithFrame(rect(16.0, y, width - 32.0, 1.0))
          row.setBackgroundColor(IosStage.color(card.color))
          go.iosui.setCornerRadius(row, 18.0)
          val inner = width - 72.0
          val nh = label(row, card.name, 20.0, 18.0, inner, 20.0, 0.7,
            "UICTFontTextStyleTitle3", Color.black)
          val sh = label(row, card.state, 20.0, 24.0 + nh, inner, 15.0, 0.0,
            "UICTFontTextStyleSubhead", Color.black)
          var bottom = 24.0 + nh + sh
          var value = card.state
          if card.unheard > 0 then
            val badge = card.unheard.toString + " unheard"
            bottom += 8.0 + label(row, badge, 20.0, bottom + 8.0, inner, 15.0, 0.7,
              "UICTFontTextStyleSubhead", Color.black)
            value = value + ", " + badge
          if card.mark > 0 then
            val square = go.uikit.getUIViewClass().alloc().initWithFrame(rect(width - 66.0, 18.0, 8.0, 8.0))
            square.setBackgroundColor(IosStage.color(Color.black))
            row.addSubview(square)
            go.iosui.releaseView(square)
            if card.mark == 2 then value = value + ", not delivered"
          row.setFrame(rect(16.0, y, width - 32.0, bottom + 18.0))
          val ax = go.iosui.asObject(row)
          ax.setIsAccessibilityElement(true)
          ax.setAccessibilityLabel(card.name)
          ax.setAccessibilityValue(value)
          go.iosui.addTap(row, ui.target, index)
          ui.scroll.addSubview(row)
          go.iosui.releaseView(row)
          views = row :: views
          y += bottom + 30.0
          index += 1
          cur = tail
        case Nil => going = false
    go.iosui.asScroll(ui.scroll).setContentSize(go.uikit.CGSize(width, y + 16.0))
    println("native contacts rows=" + index + " content-height=" + y)
    PhoneContactsUI(ui.root, ui.scroll, ui.target, views, cards,
      width, bounds.size.height, scale)

  def sameCards(a: List[Present.CardData], b: List[Present.CardData]): Boolean = a match
    case h :: t => b match
      case k :: u =>
        h.key == k.key && h.name == k.name && h.color == k.color &&
          h.state == k.state && h.unheard == k.unheard && h.mark == k.mark &&
          h.sending == k.sending && sameCards(t, u)
      case Nil => false
    case Nil => b match
      case Nil => true
      case _ => false

  /** Simulator checks inspect the mounted native hierarchy and invoke both
   *  input paths. The second fixture also checks long text and scroll extent. */
  def test(): Unit =
    val cards = Present.CardData("family", "Family", 0xffe0, "just now", 3, 1, 2) ::
      Present.CardData("alice", "Alice with a long contact name that wraps across several lines",
        0x07ff, "no messages", 0, 2, 0) :: Nil
    pending.set(PhoneContactsFrame(true, cards))
    applyFrame()
    mounted.get() match
      case m: Some[PhoneContactsUI] =>
        val ui = m.value
        InterpTest.check(go.iosui.viewClassName(ui.scroll) == "UIScrollView", "native contacts scroll")
        InterpTest.check(go.iosui.subviewCount(ui.scroll) >= 3, "native contacts hierarchy")
        val row = go.iosui.subviewAt(ui.scroll, 1)
        InterpTest.check(go.iosui.asObject(row).accessibilityLabel() == "Family", "native contact label")
        InterpTest.check(go.iosui.asObject(row).accessibilityValue() == "just now, 3 unheard", "native contact value")
        go.iosui.invokeTap(row, ui.target)
        InterpTest.check(takeOpen() == "family", "native contact recognizer action")
        val activated = go.iosui.asObject(row).accessibilityActivate()
        InterpTest.check(activated && takeOpen() == "family", "native contact accessibility action")
        val longRow = go.iosui.subviewAt(ui.scroll, 2)
        InterpTest.check(go.iosui.asObject(longRow).accessibilityLabel() ==
          "Alice with a long contact name that wraps across several lines", "native long name")
        InterpTest.check(go.iosui.asScroll(ui.scroll).contentSize().height >
          longRow.frame().origin.y + longRow.frame().size.height, "native contacts scroll extent")
      case None => InterpTest.fail("native contacts not mounted")

  /** UIScrollView owns private indicator subviews too. Keep row handles
   *  independently of UIKit's subview order. The owned list is reversed. */
  def rowAt(ui: PhoneContactsUI, index: Int): Option[go.uikit.UIView] =
    var n = -1
    var count = ui.rows
    var counting = true
    while counting do
      count match
        case _ :: t =>
          n += 1
          count = t
        case Nil => counting = false
    var remaining = n - 1 - index
    var cur = ui.rows
    var out: Option[go.uikit.UIView] = None
    var going = remaining >= 0
    while going do
      cur match
        case h :: t =>
          if remaining == 0 then
            out = Some(h)
            going = false
          else
            remaining -= 1
            cur = t
        case Nil => going = false
    out
