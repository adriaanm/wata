/** iOS storage adapters and the transport capability used by native chrome. */
case class FbPrefs(brightness: scala.Int, timeoutIdx: scala.Int)

/** the iOS `OutboxStore`: one file per queued voice message under the state
 *  directory. `writable` is probed once — a directory we cannot write is
 *  reported non-persistent, which degrades to a memory queue for the session
 *  and says so once, rather than pretending to persist. */
final class FbOutbox(val dir: String, val writable: Boolean) extends OutboxStore:
  def read(slot: scala.Int): String = FbConfig.readSlot(dir, slot)
  def write(slot: scala.Int, data: String): Boolean =
    var ok = false
    if writable then ok = FbConfig.writeSlot(dir, slot, data)
    ok
  def clear(slot: scala.Int): Unit = FbConfig.clearSlot(dir, slot)
  def persistent(): Boolean = writable

/** wata-fb's app-edge capability extras (caps.scala) — the iroh transport
 *  is real on iOS now (plan 0062), so the "configured but unbringable"
 *  latch is IosCaps's and this shared-source name delegates to it. */
object FbCaps:
  def transportUnavailable(): Boolean = IosCaps.transportUnavailable()


/** The shared audio thread names a handset boot chime. Phone launches are silent. */
object Chirp:
  def play(): Unit = ()
