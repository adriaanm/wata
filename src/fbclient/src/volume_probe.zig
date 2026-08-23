/// Lifecycle probe for the Q6 ASM soft volume ("Playback 0 Volume").
///
/// The kernel handler (msm_pcm_volume_ctl_put in msm-pcm-q6-v2.c) only
/// applies the control to an OPEN substream, so where in the PCM lifecycle
/// the set happens decides whether it reaches the DSP. This probe sets and
/// reads the control at every stage and reports each return code:
///
///   1. no stream open          (expect: cached only / kernel no-op)
///   2. after pcm_open          (prtd exists — the proposed wata fix point)
///   3. after first period      (stream RUNNING past start_threshold)
///   4. after drain + close     (back to no-substream)
///
/// Build:  zig build volume-probe -Dtarget=arm-linux-musleabihf -Doptimize=ReleaseSafe
/// Run:    scp zig-out/bin/volume-probe bq268:/tmp/ && ssh bq268 /tmp/volume-probe
///
/// Spec: docs/planning/asm-stream-volume.md
const std = @import("std");
const alsa = @import("alsa.zig");
const c = alsa.c;

const print = std.debug.print;
const CTL_NAME = "Playback 0 Volume";
const TARGET_VOL: c_int = 8192;
const TONE_SECONDS = 2;

fn report(stage: []const u8, ctl: ?*c.struct_mixer_ctl) void {
    const set_rc = c.mixer_ctl_set_value(ctl, 0, TARGET_VOL);
    const read_back = c.mixer_ctl_get_value(ctl, 0);
    print("{s}: set rc={d} readback={d}\n", .{ stage, set_rc, read_back });
}

pub fn main() !u8 {
    const mixer = c.mixer_open(0) orelse {
        print("FATAL: mixer_open(0) failed\n", .{});
        return 1;
    };
    defer c.mixer_close(mixer);
    const ctl = c.mixer_get_ctl_by_name(mixer, CTL_NAME) orelse {
        print("FATAL: control '{s}' not found\n", .{CTL_NAME});
        return 1;
    };

    report("1. no stream open   ", ctl);

    var pb = alsa.Playback.open() catch {
        print("FATAL: pcm_open failed\n", .{});
        return 1;
    };
    // No defer close — closed explicitly before stage 4; on error paths the
    // process exit reclaims the fd (this is a throwaway probe).

    report("2. after pcm_open   ", ctl);

    // 2s 440 Hz mono sine, S16_LE @ 48 kHz, sized to whole periods so the
    // final write is not sub-period (sub-period writes stall on the Q6).
    const total_frames = blk: {
        const want = alsa.SAMPLE_RATE * TONE_SECONDS;
        break :blk want - (want % alsa.FRAMES_PER_PERIOD);
    };
    var buf: [total_frames * alsa.FRAME_SIZE]u8 = undefined;
    for (0..total_frames) |i| {
        const t = @as(f64, @floatFromInt(i)) / @as(f64, @floatFromInt(alsa.SAMPLE_RATE));
        const v: i16 = @intFromFloat(28000.0 * @sin(2.0 * std.math.pi * 440.0 * t));
        std.mem.writeInt(i16, buf[i * 2 ..][0..2], v, .little);
    }

    // One period starts the stream (start_threshold = FRAMES_PER_PERIOD).
    try pb.writeFrames(buf[0..alsa.PERIOD_BYTES]);

    report("3. stream running   ", ctl);

    // Rest of the tone in one write, production-style, then drain.
    try pb.writeFrames(buf[alsa.PERIOD_BYTES..]);
    pb.drain();
    pb.close();

    report("4. after close      ", ctl);

    print("done — tone should have been audible if the output path works\n", .{});
    return 0;
}
