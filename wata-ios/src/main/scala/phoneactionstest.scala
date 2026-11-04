/** Reordering and unrelated audio must not change a native action's target. */
object PhoneActionsTest:
  def run(): Unit =
    val client = PhonePlaybackTest.client(200)
    val events = sgo.makeChan[AudioEvt](16)
    val alice = InterpTest.dmConv("!alice", "@alice:h", "Alice", 100L)
    val bob = InterpTest.dmConv("!bob", "@bob:h", "Bob", 200L)
    val snap = InterpTest.snapOf(bob :: alice :: Nil)
    val ctx = FrameCtx(snap, Syncing(), client, client.audioCmds, events)
    val opened = WataLogic.enterConv(WataLogic.initial(), 0, "!alice")
    val updated = WataLogic.reconcile(opened, ctx)
    InterpTest.check(updated.convContactIdx == 1 && updated.conversationKey == "!alice",
      "native open conversation follows identity across reorder")
    val playing = WataLogic.withPlaying(updated, true, "!alice", "$clip")
    val chime = WataLogic.onAudioEvent(playing, AePlaybackDone(), ctx)
    InterpTest.check(chime.playing && chime.playingId == "$clip", "untagged completion preserves current request")
    InterpTest.check(client.actions.tryReceive().isEmpty, "untagged completion emits no receipt")
    WataLogic.uploadRecording(ctx, opened, Bytes.empty, 500L)
    client.actions.tryReceive() match
      case a: Some[Action] => a.value match
        case v: ActSendVoice => InterpTest.check(v.roomId == "!alice", "recording upload follows conversation identity")
        case _ => InterpTest.fail("recording did not submit voice")
      case None => InterpTest.fail("recording action missing")
    val missing = FrameCtx(InterpTest.snapOf(bob :: Nil), Syncing(), client, client.audioCmds, events)
    WataLogic.uploadRecording(missing, opened, Bytes.empty, 500L)
    InterpTest.check(client.actions.tryReceive().isEmpty, "removed conversation cannot redirect a recording")
    val closed = WataLogic.reconcile(opened, missing)
    closed.view match
      case _: VContacts => ()
      case _ => InterpTest.fail("removed conversation did not return to contacts")
