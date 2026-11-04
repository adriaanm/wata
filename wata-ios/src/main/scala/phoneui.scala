/** Shared native geometry helpers. Call only from the UIKit main queue. */
object PhoneUI:
  def rect(x: Double, y: Double, w: Double, h: Double): go.uikit.CGRect =
    go.uikit.CGRect(go.uikit.CGPoint(x, y), go.uikit.CGSize(w, h))

  /** Measure wrapped labels after scaling the system font, so accessibility
   *  sizes grow both card heights and the scrollable content. */
  def label(parent: go.uikit.UIView, text: String, x: Double, y: Double,
      width: Double, points: Double, weight: Double, style: String,
      color: Int): Double =
    val v = go.iosui.allocLabelAsView().initWithFrame(rect(x, y, width, 1.0))
    val l = go.iosui.asLabel(v)
    l.setText(text)
    l.setNumberOfLines(0)
    l.setTextColor(PhoneUI.colorA(color, if weight < 0.5 then 180 else 255))
    val font = go.uikit.getUIFontClass().systemFontOfSizeWeight(points, weight)
    l.setFont(go.uikit.getUIFontMetricsClass().metricsForTextStyle(style).scaledFontForFont(font))
    val size = v.sizeThatFits(go.uikit.CGSize(width, 100000.0))
    v.setFrame(rect(x, y, width, size.height))
    parent.addSubview(v)
    go.iosui.releaseView(v)
    size.height

  def color(c: Int): go.uikit.UIColor = colorA(c, 255)
  def colorA(c: Int, alpha: Int): go.uikit.UIColor =
    val r = (c >> 11) & 31
    val g = (c >> 5) & 63
    val b = c & 31
    val a = if alpha < 0 then 0 else if alpha > 255 then 255 else alpha
    go.uikit.getUIColorClass().colorWithRedGreenBlueAlpha(
      ((r << 3) | (r >> 2)).toDouble / 255.0,
      ((g << 2) | (g >> 4)).toDouble / 255.0,
      ((b << 3) | (b >> 2)).toDouble / 255.0, a.toDouble / 255.0)

  def chromeHeight(): Double =
    go.uikit.getUIFontMetricsClass().metricsForTextStyle("UICTFontTextStyleFootnote").scaledValueForValue(22.0) + 16.0
  def contentBounds(): go.uikit.CGRect =
    val b = go.iosshell.containerBounds()
    rect(0.0, 0.0, b.size.width, b.size.height - chromeHeight())
  def contentFrame(): go.uikit.CGRect =
    val b = contentBounds()
    rect(0.0, chromeHeight(), b.size.width, b.size.height)
