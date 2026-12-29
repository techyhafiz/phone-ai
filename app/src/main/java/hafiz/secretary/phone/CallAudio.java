package hafiz.secretary.phone;

import android.annotation.SuppressLint;
import android.media.*;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import java.util.Arrays;
import java.util.ArrayDeque;

@SuppressWarnings("deprecation")
final class CallAudio {
    interface Input {
        void send(byte[] pcm);
        void error();
    }
    private final AudioManager manager;
    private final AudioFocusRequest focus;
    private final boolean priorSpeaker;
    private final int priorMode;
    // Eight seconds of 24 kHz, 16-bit mono PCM absorbs short generation bursts.
    private static final int MAX_QUEUED_PCM_BYTES=384000;
    private record Frame(byte[] data,long generation) {}
    private final ArrayDeque<Frame> frames=new ArrayDeque<>();
    private int queuedBytes;
    private long playingGeneration=-1;
    private final Object speakerLock = new Object();
    private AudioRecord mic;
    private AudioTrack speaker;
    private AcousticEchoCanceler echo;
    private NoiseSuppressor noise;
    private Thread reader, player;
    private volatile boolean stopped, captureStopped;
    volatile boolean muted;
    private volatile long playbackGeneration;
    private volatile long silenceAfter;
    private volatile long lastAudibleAt;

    CallAudio(AudioManager manager, Runnable lost) {
        this.manager = manager;
        priorMode = manager.getMode();
        priorSpeaker = manager.isSpeakerphoneOn();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes()).setOnAudioFocusChangeListener(change -> {
                    if (!stopped && change<0) lost.run();
                }).build();
    }
    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }
    void speaker(boolean on) { manager.setSpeakerphoneOn(on); }

    @SuppressLint("MissingPermission")
    void start(Input input) {
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            throw new IllegalStateException("Audio busy");
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        speaker(true);
        int encoding = AudioFormat.ENCODING_PCM_16BIT;
        int in = AudioFormat.CHANNEL_IN_MONO, out = AudioFormat.CHANNEL_OUT_MONO;
        // VOICE_COMMUNICATION + AEC + NoiseSuppressor reduces ambient noise and speakerphone
        // echo bleed that otherwise trigger false VAD interruptions.
        // Source: https://developer.android.com/reference/android/media/audiofx/AcousticEchoCanceler
        mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,16000,in,encoding,
                Math.max(12800,2 * AudioRecord.getMinBufferSize(16000,in,encoding)));
        int sessionId = mic.getAudioSessionId();
        if (AcousticEchoCanceler.isAvailable()) {
            echo = AcousticEchoCanceler.create(sessionId);
            if (echo != null) echo.setEnabled(true);
        }
        if (NoiseSuppressor.isAvailable()) {
            noise = NoiseSuppressor.create(sessionId);
            if (noise != null) noise.setEnabled(true);
        }
        // 500ms hardware buffer at 24 kHz 16-bit mono (48,000 B/s) prevents jitter underrun chops.
        int outBuf = Math.max(24000, 2 * AudioTrack.getMinBufferSize(24000,out,encoding));
        speaker = new AudioTrack.Builder().setAudioAttributes(attributes()).setAudioFormat(new AudioFormat.Builder()
                .setEncoding(encoding).setSampleRate(24000).setChannelMask(out).build())
                .setBufferSizeInBytes(outBuf).build();
        speaker.play();
        mic.startRecording();
        if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        reader = new Thread(() -> {
            byte[] pcm = new byte[3200];
            try {
                while (!stopped && !captureStopped) {
                    int n = mic.read(pcm,0,pcm.length);
                    if (n < 0) throw new IllegalStateException();
                    if (n == 0 || stopped || captureStopped) continue;
                    if (muted) Arrays.fill(pcm,0,n,(byte)0);
                    input.send(n==pcm.length ? pcm : Arrays.copyOf(pcm,n));
                }
            } catch (RuntimeException e) { if (!stopped && !captureStopped) input.error(); }
        },"Secretary microphone");
        player = new Thread(() -> {
            try {
                while (!stopped) {
                    Frame frame=nextFrame();
                    if (frame==null) break;
                    byte[] data=frame.data;
                    long turn=frame.generation;
                    for (int i=0; i<data.length && !stopped;) {
                        int chunk = Math.min(data.length-i,1200);
                        int n;
                        synchronized (speakerLock) {
                            if (stopped || speaker==null || turn!=playbackGeneration) break;
                            n = speaker.write(data,i,chunk,AudioTrack.WRITE_NON_BLOCKING);
                            if (n>0 && audible(data,i,n)) {
                                long now=android.os.SystemClock.elapsedRealtime();
                                lastAudibleAt=now;
                                silenceAfter=now+450;
                            }
                        }
                        if (n<0) throw new IllegalStateException();
                        if (n==0) {
                            Thread.sleep(10);
                            continue;
                        }
                        i+=n;
                    }
                    synchronized (speakerLock) { playingGeneration=-1; }
                }
            } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            catch (RuntimeException e) { if (!stopped) input.error(); }
        },"Secretary speaker");
        reader.start();
        player.start();
    }
    private Frame nextFrame() throws InterruptedException {
        synchronized (speakerLock) {
            while (!stopped && frames.isEmpty()) speakerLock.wait();
            if (stopped) return null;
            Frame frame=frames.removeFirst();
            queuedBytes-=frame.data.length;
            playingGeneration=frame.generation;
            return frame;
        }
    }
    private void flushSpeakerLocked() {
        if (!stopped && speaker != null && speaker.getState() == AudioTrack.STATE_INITIALIZED) {
            try {
                speaker.pause();
                speaker.flush();
                speaker.play();
            } catch (IllegalStateException ignored) {}
        }
    }
    boolean output(byte[] pcm) {
        if (stopped || pcm==null || pcm.length==0 || (pcm.length&1)!=0) return true;
        synchronized (speakerLock) {
            if (stopped) return true;
            if (pcm.length>MAX_QUEUED_PCM_BYTES-queuedBytes) return false;
            frames.addLast(new Frame(pcm,playbackGeneration));
            queuedBytes+=pcm.length;
            speakerLock.notify();
            return true;
        }
    }
    // Duplex delivers PCM during pauses too. Only audible playback should show Speaking
    // or hold the WhatsApp handoff open. Samples are signed little-endian 16-bit mono.
    static boolean audible(byte[] pcm,int offset,int length) {
        long energy=0;
        for (int i=offset;i+1<offset+length;i+=2) {
            int sample=(pcm[i]&255) | (pcm[i+1]<<8);
            energy+=(long)sample*sample;
        }
        return length>1 && energy>(length/2L)*128*128;
    }
    boolean speaking() { return android.os.SystemClock.elapsedRealtime()<silenceAfter; }
    boolean hasQueuedAudio() {
        synchronized (speakerLock) { return playingGeneration==playbackGeneration || !frames.isEmpty(); }
    }
    long lastAudibleAt() { return lastAudibleAt; }
    void interrupt() {
        synchronized (speakerLock) {
            playbackGeneration++;
            silenceAfter=0;
            frames.clear();
            queuedBytes=0;
            flushSpeakerLocked();
        }
    }
    void stopCapture() {
        if (captureStopped) return;
        captureStopped=true;
        if (reader!=null) reader.interrupt();
        if (mic!=null) {
            try { mic.stop(); } catch (IllegalStateException ignored) { }
            if (echo!=null) { try { echo.release(); } catch (RuntimeException ignored) {} echo=null; }
            if (noise!=null) { try { noise.release(); } catch (RuntimeException ignored) {} noise=null; }
            mic.release();
        }
    }
    void close() { close(false); }
    void close(boolean phone) {
        if (stopped) return;
        stopped = true;
        if (player!=null) player.interrupt();
        stopCapture();
        synchronized (speakerLock) {
            frames.clear();
            queuedBytes=0;
            if (speaker!=null) {
                try { speaker.pause(); speaker.flush(); speaker.stop(); } catch (IllegalStateException ignored) { }
                speaker.release();
                speaker=null;
            }
        }
        if (!phone) manager.setSpeakerphoneOn(priorSpeaker);
        if (manager.getMode()==AudioManager.MODE_IN_COMMUNICATION) manager.setMode(priorMode);
        manager.abandonAudioFocusRequest(focus);
    }
}
