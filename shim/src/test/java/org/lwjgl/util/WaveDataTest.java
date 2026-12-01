package org.lwjgl.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL10;

class WaveDataTest {

    @Test
    void decodesMono16BitWavViaStandardAudioSystemWithoutIllegalAccess() throws Exception {
        byte[] pcm = new byte[8];
        ByteBuffer.wrap(pcm)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) 1000)
                .putShort((short) -1000)
                .putShort((short) 2000)
                .putShort((short) -2000);
        AudioFormat fmt = new AudioFormat(44100f, 16, 1, true, false);
        ByteArrayOutputStream wavOut = new ByteArrayOutputStream();
        try (AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(pcm), fmt, pcm.length / 2)) {
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, wavOut);
        }
        byte[] wavBytes = wavOut.toByteArray();

        WaveData fromBytes = WaveData.create(wavBytes);
        assertNotNull(fromBytes);
        assertEquals(AL10.AL_FORMAT_MONO16, fromBytes.format);
        assertEquals(44100, fromBytes.samplerate);
        assertTrue(fromBytes.data.isDirect());
        assertEquals(8, fromBytes.data.remaining());
        assertEquals((short) 1000, fromBytes.data.asShortBuffer().get(0));
        assertEquals((short) -2000, fromBytes.data.asShortBuffer().get(3));

        ByteBuffer wrapped = ByteBuffer.wrap(wavBytes);
        WaveData fromBuffer = WaveData.create(wrapped);
        assertNotNull(fromBuffer);
        assertEquals(0, wrapped.position());
        assertEquals(AL10.AL_FORMAT_MONO16, fromBuffer.format);
        fromBuffer.dispose();
        assertEquals(0, fromBuffer.data.position());
    }
}
