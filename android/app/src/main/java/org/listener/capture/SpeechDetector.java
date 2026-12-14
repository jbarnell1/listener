package org.listener.capture;

import com.konovalov.vad.webrtc.VadWebRTC;
import com.konovalov.vad.webrtc.config.FrameSize;
import com.konovalov.vad.webrtc.config.Mode;
import com.konovalov.vad.webrtc.config.SampleRate;

/** WebRTC's local GMM. Only run native analysis on audible input and a short settling tail. */
final class SpeechDetector implements AutoCloseable {
    private final VadWebRTC vad = new VadWebRTC(SampleRate.SAMPLE_RATE_16K,
            FrameSize.FRAME_SIZE_320, Mode.AGGRESSIVE, 0, 0);
    private final short[] window = new short[320];
    private int settling;

    boolean speech(short[] frame) {
        long power = 0, low = Long.MAX_VALUE, high = 0;
        for (int i = 0; i < frame.length; i += window.length) {
            long energy = 0;
            for (int k = i; k < i + window.length; k++) energy += frame[k] * frame[k];
            power += energy;
            low = Math.min(low, energy);
            high = Math.max(high, energy);
        }
        // A deliberately low floor (about -60 dBFS) leaves quiet speech to WebRTC.
        boolean audible = power >= 32L * 32 * frame.length;
        // Like the board, reject unmodulated hum/hiss even if the VAD votes speech.
        // Compare 20 ms energy within this 100 ms frame, so a single level change
        // cannot open a clip. Feed a short tail to clear WebRTC's internal hangover.
        boolean candidate = audible && high > low * 1.55;
        if (candidate) settling = 3;
        else if (settling == 0) return false;
        else settling--;

        int votes = 0;
        for (int offset = 0; offset < frame.length; offset += window.length) {
            System.arraycopy(frame, offset, window, 0, window.length);
            if (vad.isSpeech(window)) votes++;
        }
        return candidate && votes >= 3;
    }

    @Override public void close() { vad.close(); }
}
