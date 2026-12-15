package org.listener.capture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Frames are 100 ms. Only start a clip after consecutive speech decisions or Remember. */
final class Segmenter {
    static final int RATE = 16000, FRAME = RATE / 10;
    private static final int HISTORY = 10, HANG = 16, TAIL = 4, MAX = 900;
    private final short[][] history = new short[HISTORY][FRAME];
    private int next, buffered, quiet, hits, markFrames, frames, completed;
    private boolean marked;
    private ByteBuffer wav;
    interface Sink { void accept(byte[] wav, boolean marked) throws Exception; }
    private final Sink sink;
    // A trial follows the same timing without assembling or serializing audio.
    Segmenter(Sink sink) { this.sink = sink; }

    void remember() { markFrames = 150; }
    boolean capturing() { return frames > 0; }
    int selected() { return completed + frames - Math.max(0, quiet - TAIL); }
    int clips() { return clips; }
    private int clips;

    void push(short[] frame, boolean speech) throws Exception {
        if (frames == 0) {
            if (sink != null) System.arraycopy(frame, 0, history[next], 0, FRAME);
            next = (next + 1) % HISTORY;
            buffered = Math.min(HISTORY, buffered + 1);
            hits = speech ? hits + 1 : 0;
            if (hits < 2 && markFrames == 0) return;
            if (sink != null && wav == null)
                wav = ByteBuffer.allocate(44 + MAX * FRAME * 2).order(ByteOrder.LITTLE_ENDIAN);
            if (wav != null) wav.position(44);
            for (int i = buffered; i > 0; i--) append(history[(next + HISTORY - i) % HISTORY]);
            buffered = hits = 0;
        } else append(frame);
        if (markFrames > 0) { marked = true; markFrames--; }
        quiet = speech || markFrames > 0 ? 0 : quiet + 1;
        if (quiet >= HANG || frames == MAX) flush();
    }

    private void append(short[] frame) {
        frames++;
        if (wav == null) return;
        wav.asShortBuffer().put(frame);
        wav.position(wav.position() + FRAME * 2);
    }

    // Do not carry lead-in audio, a pending mark or partial speech across an interruption.
    void interrupt() throws Exception {
        flush();
        next = buffered = hits = markFrames = 0;
        for (short[] samples : history) java.util.Arrays.fill(samples, (short) 0);
    }

    void flush() throws Exception {
        if (frames == 0) return;
        int kept = selected() - completed;
        if (sink != null) writeWave(44 + kept * FRAME * 2);
        completed += kept;
        clips++;
        frames = quiet = 0;
        marked = false;
    }

    private void writeWave(int size) throws Exception {
        wav.rewind();
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(size - 8);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        wav.putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2);
        wav.putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(size - 44);
        sink.accept(java.util.Arrays.copyOf(wav.array(), size), marked);
    }
}
