// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.util.Arrays;

/** The last actuator record may be followed by silence or by the stream going idle. */
public final class HapticDetectorTest implements HapticDetector.Sink {
    private int taps, updates, ends;
    private float strength, pitch;
    private final StringBuilder events = new StringBuilder();

    @Override public void tap(float strength, float hz) {
        events.append("T ").append(strength).append(" ").append(hz).append("\n");
        taps++;
        this.strength = strength;
        pitch = hz;
    }

    @Override public void sustain(float strength, float hz) {
        events.append("V ").append(strength).append(" ").append(hz).append("\n");
        updates++;
    }

    @Override public void sustainEnd() {
        events.append("E\n");
        ends++;
    }

    private static HapticDetectorTest run(int amplitude, int cycles, boolean silence) {
        HapticDetectorTest sink = new HapticDetectorTest();
        HapticDetector detector = new HapticDetector(48000, sink);
        byte[] record = new byte[512]; // one 187.5 Hz cycle
        for (int i = 0; i < 256; i++) {
            int value = (int) (amplitude * Math.sin(2 * Math.PI * i / 256));
            record[2 * i] = (byte) value;
            record[2 * i + 1] = (byte) (value >> 8);
        }
        for (int i = 0; i < cycles; i++) detector.feed(record, record.length);
        if (silence) detector.feed(new byte[1024], 1024);
        detector.end();
        detector.end();
        if (detector.active()) throw new AssertionError();
        return sink;
    }

    private static void put(byte[] pcm, int frame, int value) {
        pcm[2 * frame] = (byte) value;
        pcm[2 * frame + 1] = (byte) (value >> 8);
    }

    private static void idlePrefix() {
        // Exact zeros, then subthreshold PCM, then a sharp onset and a sustained
        // vibration. Shift across every offset into the four-sample zero scan.
        for (int shift = 0; shift < 8; shift++) {
            byte[] pcm = new byte[2 * (8000 + shift) + 1];
            for (int i = 0; i < 8; i++) put(pcm, 40 + shift + i, i % 2 == 0 ? -249 : 249);
            for (int i = 0; i < 5500; i++)
                put(pcm, 48 + shift + i, (int) (12000 * Math.cos(2 * Math.PI * i / 256)));
            pcm[pcm.length - 1] = (byte) 0xff;  // not a complete sample
            HapticDetectorTest bulk = new HapticDetectorTest(), single = new HapticDetectorTest();
            HapticDetector d = new HapticDetector(48000, bulk);
            d.feed(pcm, pcm.length);
            d.end();
            d = new HapticDetector(48000, single);
            for (int i = 0; i + 1 < pcm.length; i += 2)
                d.feed(Arrays.copyOfRange(pcm, i, i + 2), 2);
            d.end();
            if (bulk.taps != 1 || bulk.updates == 0 || bulk.ends != 1
                    || !bulk.events.toString().equals(single.events.toString()))
                throw new AssertionError("different event sequence at onset offset " + shift);
        }
    }

    public static void main(String[] args) {
        idlePrefix();
        for (int amplitude : new int[]{0, 500, 1100, 12000}) {
            HapticDetectorTest quiet = run(amplitude, 1, true);
            HapticDetectorTest idle = run(amplitude, 1, false);
            int taps = amplitude > 750 ? 1 : 0;
            if (quiet.taps != taps || idle.taps != taps || quiet.strength != idle.strength
                    || quiet.pitch != idle.pitch || idle.updates != 0 || idle.ends != 0)
                throw new AssertionError(amplitude + " silence=" + quiet.taps + " idle=" + idle.taps);
        }
        for (boolean silence : new boolean[]{false, true}) {
            HapticDetectorTest buzz = run(12000, 20, silence);
            if (buzz.taps != 1 || buzz.updates == 0 || buzz.ends != 1) throw new AssertionError();
        }
        System.out.println("HapticDetector OK");
    }
}
