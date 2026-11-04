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
    l.setTextColor(IosStage.colorA(color, if weight < 0.5 then 180 else 255))
    val font = go.uikit.getUIFontClass().systemFontOfSizeWeight(points, weight)
    l.setFont(go.uikit.getUIFontMetricsClass().metricsForTextStyle(style).scaledFontForFont(font))
    val size = v.sizeThatFits(go.uikit.CGSize(width, 100000.0))
    v.setFrame(rect(x, y, width, size.height))
    parent.addSubview(v)
    go.iosui.releaseView(v)
    size.height

