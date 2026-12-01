package org.lwjgl.util;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.openal.AL10;

public class WaveData {

    public final ByteBuffer data;
    public final int format;
    public final int samplerate;

    private WaveData(ByteBuffer data, int format, int samplerate) {
        this.data = data;
        this.format = format;
        this.samplerate = samplerate;
    }

    public void dispose() {
        data.clear();
    }

    public static WaveData create(URL path) {
        if (path == null) {
            return null;
        }
        try (InputStream raw = path.openStream();
                BufferedInputStream buffered = new BufferedInputStream(raw);
                AudioInputStream ais = AudioSystem.getAudioInputStream(buffered)) {
            return create(ais);
        } catch (IOException | UnsupportedAudioFileException e) {
            LWJGLUtil.log("Unable to create from: " + path + ", " + e.getMessage());
            return null;
        }
    }

    public static WaveData create(String path) {
        if (path == null) {
            return null;
        }
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = WaveData.class.getClassLoader();
        }
        return cl == null ? null : create(cl.getResource(path));
    }

    public static WaveData create(InputStream is) {
        if (is == null) {
            return null;
        }
        try {
            InputStream buffered = is.markSupported() ? is : new BufferedInputStream(is);
            return create(AudioSystem.getAudioInputStream(buffered));
        } catch (IOException | UnsupportedAudioFileException e) {
            LWJGLUtil.log("Unable to create from inputstream, " + e.getMessage());
            return null;
        }
    }

    public static WaveData create(byte[] buffer) {
        if (buffer == null) {
            return null;
        }
        return create(new ByteArrayInputStream(buffer));
    }

    public static WaveData create(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        ByteBuffer dup = buffer.duplicate();
        byte[] bytes = new byte[dup.remaining()];
        dup.get(bytes);
        return create(bytes);
    }

    public static WaveData create(AudioInputStream ais) {
        if (ais == null) {
            return null;
        }
        try {
            AudioFormat audioFormat = ais.getFormat();
            int channels = resolveOpenALFormat(audioFormat);
            byte[] rawBytes = readAllBytes(ais);
            ByteBuffer pcm = convertAudioBytes(
                    rawBytes,
                    audioFormat.getSampleSizeInBits() == 16,
                    audioFormat.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            return new WaveData(pcm, channels, (int) audioFormat.getSampleRate());
        } catch (IOException e) {
            LWJGLUtil.log("Unable to read audio stream, " + e.getMessage());
            return null;
        } finally {
            try {
                ais.close();
            } catch (IOException ignored) {
                // Best-effort close matching LWJGL 2 behavior.
            }
        }
    }

    private static int resolveOpenALFormat(AudioFormat format) {
        int channels = format.getChannels();
        int sampleSize = format.getSampleSizeInBits();
        if (channels == 1) {
            if (sampleSize == 8) {
                return AL10.AL_FORMAT_MONO8;
            }
            if (sampleSize == 16) {
                return AL10.AL_FORMAT_MONO16;
            }
            throw new IllegalArgumentException("Illegal sample size: " + sampleSize);
        }
        if (channels == 2) {
            if (sampleSize == 8) {
                return AL10.AL_FORMAT_STEREO8;
            }
            if (sampleSize == 16) {
                return AL10.AL_FORMAT_STEREO16;
            }
            throw new IllegalArgumentException("Illegal sample size: " + sampleSize);
        }
        throw new IllegalArgumentException("Only mono or stereo is supported, got " + channels);
    }

    private static byte[] readAllBytes(AudioInputStream ais) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = ais.read(chunk, 0, chunk.length)) != -1) {
            out.write(chunk, 0, read);
        }
        return out.toByteArray();
    }

    private static ByteBuffer convertAudioBytes(byte[] audioBytes, boolean twoByteData, ByteOrder order) {
        ByteBuffer dest = ByteBuffer.allocateDirect(audioBytes.length).order(ByteOrder.nativeOrder());
        if (twoByteData) {
            ByteBuffer src = ByteBuffer.wrap(audioBytes).order(order);
            ShortBuffer destShort = dest.asShortBuffer();
            ShortBuffer srcShort = src.asShortBuffer();
            while (srcShort.hasRemaining()) {
                destShort.put(srcShort.get());
            }
        } else {
            dest.put(audioBytes);
        }
        dest.rewind();
        return dest;
    }
}
