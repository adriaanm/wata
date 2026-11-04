/** Native startup/setup and the connection strip share system typography. */
case class PhoneChromeFrame(mode: String, title: String, detail: String,
  code: String, connection: String, action: String) derives CanEqual
case class PhoneChromeUI(root: go.uikit.UIView, scroll: go.uikit.UIView, content: go.uikit.UIView,
  target: go.iosui.ActionTarget, frame: PhoneChromeFrame, width: Double, height: Double,
  scale: Double, button: Option[go.uikit.UIView])

object PhoneChrome:
  import PhoneUI.{rect, label}
  private val pending: sgo.Atomic[PhoneChromeFrame] = sgo.atomic(
    PhoneChromeFrame("boot", "Starting Wata", "Connecting to your family…", "", "Connecting…", ""))
  private val mounted: sgo.Atomic[Option[PhoneChromeUI]] = sgo.atomic(None)
  private val actionWanted: sgo.Atomic[String] = sgo.atomic("")
  // WORKAROUND [WATA-IOS-NATIVE-ACTION-CALLBACK]: registered native ABI.
  val actionCb: go.Uintptr = go.callback((tag: Int) => PhoneChrome.activate())
  val applyCb: go.Uintptr = go.callback(() => PhoneChrome.applyFrame())

  def boot(): PhoneChromeFrame =
    PhoneChromeFrame("boot", "Starting Wata", "Connecting to your family…", "", "Connecting…", "Retry now")
  def setup(): PhoneChromeFrame =
    PhoneChromeFrame("setup", "Set up Wata", "Tap Add this phone on your family admin page in Safari.", "", "", "Open family admin")
  def error(message: String): PhoneChromeFrame =
    PhoneChromeFrame("error", "Wata needs attention", message, "", "Offline", "")

  def connection(n: NetState): String = n.health match
    case _: NetLive => "Connected"
    case _: NetReconnecting => "Reconnecting…"
    case _: NetDown => "Offline"

  /** Preserve enrolment effects explicitly; drawing never initiates network work. */
  def forSession(snap: StateSnapshot, conn: ConnectionState, net: NetState): PhoneChromeFrame =
    val status = connection(net)
    if !NetStatus.everLive() && Enrol.required() then
      Enrol.announceOnce()
      val enrol = Enrol.snap("Approve this phone on your family admin page.")
      val detail = if Enrol.idError() != "" then "This phone could not create its device key."
        else "Approve this phone on your family admin page in Safari. You can also enter this code there."
      PhoneChromeFrame("enrol", "Add this phone", detail, enrol.code, status, "Open family admin")
    else if !NetStatus.everLive() then
      var detail = "Connecting to your family…"
      if FbCaps.transportUnavailable() then detail = "The family transport is unavailable."
      else if !NetStatus.clockOk() then detail = "Waiting for the phone’s clock."
      else if Enrol.provisioning() then detail = "Phone approved. Preparing your account…"
      else conn match
        case _: ConnAuthRejected => detail = "Your account was rejected. Check your family setup."
        case _: ConnError => detail = "Cannot reach your family server. Wata will keep trying."
        case _ => ()
      PhoneChromeFrame("boot", "Starting Wata", detail, "", status, "Retry now")
    else if !snap.hasSelfUser || snap.conversations == Nil then
      PhoneChromeFrame("boot", "Your family", "Waiting for your contacts…", "", status, "Retry now")
    else PhoneChromeFrame("", "", "", "", status, "")

  def submit(f: PhoneChromeFrame): Unit =
    pending.set(f)
    go.iosui.onMain(applyCb)
  def activate(): Unit =
    go.iosui.assertMainThread()
    mounted.get() match
      case m: Some[PhoneChromeUI] => actionWanted.set(m.value.frame.mode)
      case None => ()
  def takeAction(): String = actionWanted.getAndSet("")
  def openAdmin(mode: String): Unit =
    if mode == "enrol" then sgo.spawn(() => Enrol.openAfterAnnounce(Enrol.nodeId()))
    else go.iosshell.openURL(Enrol.adminUrl() + "/admin")

  def create(): PhoneChromeUI =
    val b = go.iosshell.containerBounds()
    val root = go.uikit.getUIViewClass().alloc().initWithFrame(b)
    root.setBackgroundColor(PhoneUI.color(Color.black))
    val scroll = go.iosui.allocScrollAsView().initWithFrame(b)
    root.addSubview(scroll)
    go.iosui.releaseView(scroll)
    val content = go.uikit.getUIViewClass().alloc().initWithFrame(b)
    scroll.addSubview(content)
    go.iosui.releaseView(content)
    go.iosshell.adoptRoot(root)
    PhoneChromeUI(root, scroll, content, go.iosui.newActionTarget("Chrome", actionCb),
      boot(), 0.0, 0.0, 0.0, None)

  def applyFrame(): Unit =
    go.iosui.assertMainThread()
    val f = pending.get()
    var ui = mounted.get() match
      case m: Some[PhoneChromeUI] => m.value
      case None => create()
    val b = go.iosshell.containerBounds()
    val scale = go.uikit.getUIFontMetricsClass().metricsForTextStyle("UICTFontTextStyleBody").scaledValueForValue(1.0)
    if ui.frame != f || ui.width != b.size.width || ui.height != b.size.height || ui.scale != scale then
      ui = render(ui, f, b, scale)
    ui.root.superview().bringSubviewToFront(ui.root)
    mounted.set(Some(ui))

  def render(ui: PhoneChromeUI, f: PhoneChromeFrame, b: go.uikit.CGRect, scale: Double): PhoneChromeUI =
    // Replace only owned content; UIScrollView retains its private indicators.
    while go.iosui.subviewCount(ui.content) > 0 do
      go.iosui.subviewAt(ui.content, 0).removeFromSuperview()
    val modal = f.mode != ""
    val h = if modal then b.size.height else PhoneUI.chromeHeight()
    val area = rect(0.0, 0.0, b.size.width, h)
    ui.root.setFrame(area)
    ui.scroll.setFrame(area)
    val w = b.size.width - 40.0
    var y = 8.0
    if f.connection != "" then
      y += label(ui.content, f.connection, 20.0, y, w, 13.0, 0.6,
        "UICTFontTextStyleFootnote", if f.connection == "Connected" then Palette.FAMILY else Color.white)
    var button: Option[go.uikit.UIView] = None
    if modal then
      y += 40.0
      y += label(ui.content, "Wata", 20.0, y, w, 34.0, 0.7, "UICTFontTextStyleLargeTitle", Color.white) + 32.0
      y += label(ui.content, f.title, 20.0, y, w, 28.0, 0.7, "UICTFontTextStyleTitle1", Color.white) + 16.0
      y += label(ui.content, f.detail, 20.0, y, w, 17.0, 0.0, "UICTFontTextStyleBody", Color.white) + 24.0
      if f.code != "" then
        y += label(ui.content, f.code, 20.0, y, w, 22.0, 0.7, "UICTFontTextStyleTitle2", Palette.FAMILY) + 24.0
      if f.action != "" then
        val v = go.iosui.allocButtonAsView().initWithFrame(rect(20.0, y, w, 1.0))
        v.setBackgroundColor(PhoneUI.color(Color.white))
        go.iosui.setCornerRadius(v, 16.0)
        val bh = PhoneThread.setButton(v, f.action, w - 32.0, Color.black) + 28.0
        v.setFrame(rect(20.0, y, w, bh))
        go.iosui.addClick(v, ui.target, 1)
        ui.content.addSubview(v)
        go.iosui.releaseView(v)
        button = Some(v)
        y += bh
    ui.content.setFrame(rect(0.0, 0.0, b.size.width, y + 20.0))
    go.iosui.asScroll(ui.scroll).setContentSize(go.uikit.CGSize(b.size.width, y + 20.0))
    println("native chrome mode=" + (if modal then f.mode else "status") + " title=" + f.title + " connection=" + f.connection)
    PhoneChromeUI(ui.root, ui.scroll, ui.content, ui.target, f, b.size.width, b.size.height, scale, button)

  def test(): Unit =
    InterpTest.check(connection(NetState(NetLive())) == "Connected", "chrome live")
    InterpTest.check(connection(NetState(NetReconnecting())) == "Reconnecting…", "chrome reconnect")
    InterpTest.check(connection(NetState(NetDown())) == "Offline", "chrome offline")
    pending.set(setup())
    applyFrame()
    mounted.get() match
      case m: Some[PhoneChromeUI] =>
        InterpTest.check(m.value.frame.title == "Set up Wata", "native setup title")
        m.value.button match
          case b: Some[go.uikit.UIView] => go.iosui.sendControlEvent(b.value, 1)
          case None => InterpTest.fail("native setup button missing")
      case None => InterpTest.fail("native setup root missing")
    InterpTest.check(takeAction() == "setup", "native setup action")
    InterpTest.check(hasText(mountedRoot(), "Set up Wata"), "native setup label")
    pending.set(error("Your account was rejected. Check your family setup."))
    applyFrame()
    InterpTest.check(hasText(mountedRoot(), "Your account was rejected. Check your family setup."), "native error sentence")
    pending.set(PhoneChromeFrame("enrol", "Add this phone", "Approve this phone on your family admin page.", "ABCD-12345678", "Offline", "Open family admin"))
    applyFrame()
    InterpTest.check(hasText(mountedRoot(), "ABCD-12345678"), "native enrolment code")
    val b = go.iosshell.containerBounds()
    InterpTest.check(mountedRoot().frame().size.height == b.size.height, "native modal covers content")
    pending.set(PhoneChromeFrame("", "", "", "", "Reconnecting…", ""))
    applyFrame()
    InterpTest.check(hasText(mountedRoot(), "Reconnecting…"), "native reconnect label")
    InterpTest.check(mountedRoot().frame().size.height == PhoneUI.chromeHeight(), "status leaves content visible")

  def mountedRoot(): go.uikit.UIView = mounted.get() match
    case m: Some[PhoneChromeUI] => m.value.root
    case None => go.uikit.getUIViewClass().alloc().initWithFrame(rect(0.0, 0.0, 0.0, 0.0))

  def hasText(v: go.uikit.UIView, text: String): Boolean =
    var found = false
    if go.iosui.viewClassName(v) == "UILabel" then found = go.iosui.asLabel(v).text() == text
    var i = 0
    while !found && i < go.iosui.subviewCount(v) do
      found = hasText(go.iosui.subviewAt(v, i), text)
      i += 1
    found
