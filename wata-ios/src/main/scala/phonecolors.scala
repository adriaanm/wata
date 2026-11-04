/** RGB565 colour values shared with the family palette. UIKit widens them in PhoneUI. */
object Color:
  def rgb(r: scala.Int, g: scala.Int, b: scala.Int): scala.Int =
    ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3)
  val black: scala.Int     = 0x0000
  val white: scala.Int     = 0xffff
  val green: scala.Int     = 0x07e0   // rgb(0,255,0)
  val red: scala.Int       = 0xf800   // rgb(255,0,0)
  val blue: scala.Int      = 0x001f   // rgb(0,0,255)
  val cyan: scala.Int      = 0x07ff   // rgb(0,255,255)
  val yellow: scala.Int    = 0xffe0   // rgb(255,255,0)
  val orange: scala.Int    = 0xfd20   // rgb(255,165,0)
  val darkGreen: scala.Int = 0x05a0   // rgb(0,180,0)
  val darkGray: scala.Int  = 0x2945   // rgb(40,40,40)
  val midGray: scala.Int   = 0x632c   // rgb(100,100,100)

