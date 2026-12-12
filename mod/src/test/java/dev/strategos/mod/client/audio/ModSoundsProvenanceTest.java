package dev.strategos.mod.client.audio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.lwjgl.stb.STBVorbis.stb_vorbis_close;
import static org.lwjgl.stb.STBVorbis.stb_vorbis_get_info;
import static org.lwjgl.stb.STBVorbis.stb_vorbis_get_samples_float_interleaved;
import static org.lwjgl.stb.STBVorbis.stb_vorbis_open_memory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.strategos.core.client.audio.Sounds.MatchCue;
import dev.strategos.mod.registry.ModSounds;
import java.io.IOException;
import java.io.Reader;
import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.DoubleSummaryStatistics;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;

class ModSoundsProvenanceTest {
    @Test
    void registeredSoundsMapToDecodableVorbisAssetsWithProvenance() throws IOException {
        Path repo = Path.of(System.getProperty("strategos.repoRoot"));
        String assetRoot = "mod/src/main/resources/assets/strategos/";
        Path assets = repo.resolve(assetRoot);
        JsonObject definitions;
        try (Reader reader = Files.newBufferedReader(assets.resolve("sounds.json"))) {
            definitions = JsonParser.parseReader(reader).getAsJsonObject();
        }
        assertThat(definitions.keySet())
                .containsExactlyInAnyOrderElementsOf(ModSounds.SOUND_EVENTS.getEntries().stream()
                        .map(entry -> entry.getId().getPath())
                        .toList());

        for (MatchCue cue : MatchCue.values()) {
            assertThat(definitions.has(cue.sound().substring("strategos:".length())))
                    .isTrue();
        }
        String provenance = Files.readString(repo.resolve("docs/provenance.md"));
        Set<Path> referenced = new HashSet<>();
        for (var entry : definitions.entrySet()) {
            String eventId = entry.getKey();
            JsonObject event = entry.getValue().getAsJsonObject();
            boolean music = eventId.startsWith("music.");
            if (!music) {
                assertThat(event.get("subtitle").getAsString()).isNotBlank();
            }
            assertThat(event.getAsJsonArray("sounds")).isNotEmpty();
            for (JsonElement sound : event.getAsJsonArray("sounds")) {
                String id;
                if (music) {
                    JsonObject stream = sound.getAsJsonObject();
                    assertThat(stream.get("stream").getAsBoolean()).isTrue();
                    id = stream.get("name").getAsString();
                } else {
                    id = sound.getAsString();
                }
                assertThat(id).isEqualTo("strategos:" + eventId.replace('.', '/'));
                String file = "sounds/" + id.substring("strategos:".length()) + ".ogg";
                Path path = assets.resolve(file);
                assertThat(referenced.add(path))
                        .as("unique sound asset %s", file)
                        .isTrue();
                assertVorbis(path, music);
                assertThat(provenance).contains("| `" + assetRoot + file + "` | Strategos |");
            }
        }
        try (Stream<Path> paths = Files.walk(assets.resolve("sounds"))) {
            assertThat(paths.filter(path -> path.toString().endsWith(".ogg")).toList())
                    .containsExactlyInAnyOrderElementsOf(referenced);
        }
    }

    private static void assertVorbis(Path path, boolean music) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        assertThat(bytes).hasSizeGreaterThan(27);
        assertThat(new String(bytes, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("OggS");
        int packet = 27 + Byte.toUnsignedInt(bytes[26]);
        assertThat(bytes).hasSizeGreaterThanOrEqualTo(packet + 7);
        assertThat(new String(bytes, packet, 7, StandardCharsets.US_ASCII)).isEqualTo("\u0001vorbis");
        ByteBuffer encoded =
                BufferUtils.createByteBuffer(bytes.length).put(bytes).flip();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer error = stack.callocInt(1);
            long decoder = stb_vorbis_open_memory(encoded, error, null);
            try {
                assertThat(decoder)
                        .as("Vorbis decoder for %s, error %s", path, error.get(0))
                        .isNotZero();
                STBVorbisInfo format = stb_vorbis_get_info(decoder, STBVorbisInfo.malloc(stack));
                int channels = format.channels();
                assertThat(format.sample_rate()).isEqualTo(44_100);
                assertThat(channels).isEqualTo(music ? 2 : 1);
                FloatBuffer chunk = stack.mallocFloat(2048);
                DoubleSummaryStatistics pcm = new DoubleSummaryStatistics();
                int frames = stb_vorbis_get_samples_float_interleaved(decoder, channels, chunk);
                while (frames > 0) {
                    for (int sample = 0; sample < frames * channels; sample++) {
                        pcm.accept(chunk.get(sample));
                    }
                    frames = stb_vorbis_get_samples_float_interleaved(decoder, channels, chunk);
                }
                assertThat(pcm.getCount()).isPositive();
                assertThat(pcm.getMin()).isBetween(-1.0, -0.001);
                assertThat(pcm.getMax()).isBetween(0.001, 1.0);
            } finally {
                if (decoder != 0) {
                    stb_vorbis_close(decoder);
                }
                Reference.reachabilityFence(encoded);
            }
        }
    }
}
