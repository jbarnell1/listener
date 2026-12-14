package org.listener.capture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Simple energy gate. Loud non-speech can also pass. Frames are 100 ms. */
final class Segmenter {
    static final int RATE = 16000, FRAME = RATE / 10;
    private static final int HISTORY = 10, TAIL = 30, MAX = 900;
    private final short[][] history = new short[HISTORY][FRAME];
    private final ByteBuffer wav = ByteBuffer.allocate(44 + MAX * FRAME * 2).order(ByteOrder.LITTLE_ENDIAN);
    private int next, buffered, quiet, hits, markFrames;
    private double floor = 60;
    private boolean marked;
    interface Sink { void accept(byte[] wav, boolean marked) throws Exception; }
    private final Sink sink;
    Segmenter(Sink sink) { this.sink = sink; wav.position(44); }

    void remember() { markFrames = 150; }

    void push(short[] frame) throws Exception {
        long power = 0;
        for (short sample : frame) power += sample * sample;
        double rms = Math.sqrt((double) power / FRAME);
        boolean loud = rms > Math.max(120, floor * 2.5);
        if (!loud) floor = floor * .95 + rms * .05;
        if (wav.position() == 44) {
            System.arraycopy(frame, 0, history[next], 0, FRAME);
            next = (next + 1) % HISTORY;
            buffered = Math.min(HISTORY, buffered + 1);
            hits = loud ? hits + 1 : 0;
            if (hits < 2 && markFrames == 0) return;
            for (int i = buffered; i > 0; i--) append(history[(next + HISTORY - i) % HISTORY]);
            buffered = hits = 0;
        } else append(frame);
        if (markFrames > 0) { marked = true; markFrames--; }
        quiet = loud || markFrames > 0 ? 0 : quiet + 1;
        if (quiet >= TAIL || !wav.hasRemaining()) flush();
    }

    private void append(short[] frame) {
        wav.asShortBuffer().put(frame);
        wav.position(wav.position() + FRAME * 2);
    }

    void flush() throws Exception {
        int size = wav.position();
        if (size == 44) return;
        wav.rewind();
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(size - 8);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2);
        wav.putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(size - 44);
        sink.accept(java.util.Arrays.copyOf(wav.array(), size), marked);
        quiet = 0;
        marked = false;
    }
}
