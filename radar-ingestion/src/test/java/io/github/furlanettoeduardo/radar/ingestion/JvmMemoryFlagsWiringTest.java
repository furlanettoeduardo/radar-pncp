package io.github.furlanettoeduardo.radar.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Guards where the JVM memory flags live: in each image's {@code JAVA_TOOL_OPTIONS}, and nowhere
 * else.
 *
 * <p>They used to be repeated in three places, the two Dockerfiles, the local compose file and the
 * production compose file in the instance's user data, and an orchestrator's value replaces the
 * image's wholesale. One copy that drifted would put a JVM on the t3.micro without its caps, which
 * is the 400 MiB ceiling failing quietly. So the images carry them, and neither compose file may
 * set the variable. See docs/configuration.md, "Stage 11".
 */
class JvmMemoryFlagsWiringTest {

  /** The caps, and the one behaviour that makes a broken heap restart rather than limp on. */
  private static final List<String> FLAGS =
      List.of(
          "-Xmx256m",
          "-XX:+UseSerialGC",
          "-XX:TieredStopAtLevel=1",
          "-XX:ReservedCodeCacheSize=64m",
          "-XX:MaxMetaspaceSize=128m",
          "-Xss512k",
          "-XX:MaxDirectMemorySize=64m",
          "-XX:+ExitOnOutOfMemoryError");

  @ParameterizedTest
  @ValueSource(strings = {"Dockerfile", "../radar-api/Dockerfile"})
  void eachImageCarriesEveryMemoryFlag(String dockerfile) {
    String options =
        read(Path.of(dockerfile))
            .lines()
            .filter(line -> line.startsWith("ENV JAVA_TOOL_OPTIONS"))
            .findFirst()
            .orElseThrow(() -> new AssertionError(dockerfile + " sets no JAVA_TOOL_OPTIONS"));

    assertThat(options).contains(FLAGS);
  }

  @ParameterizedTest
  @ValueSource(strings = {"../docker-compose.yml", "../infra/terraform/user-data.sh.tftpl"})
  void noComposeFileReplacesThem(String composeFile) {
    assertThat(read(Path.of(composeFile)).lines())
        .as("JAVA_TOOL_OPTIONS in %s would replace the image's flags wholesale", composeFile)
        .noneMatch(line -> line.trim().startsWith("JAVA_TOOL_OPTIONS:"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"radar-api:", "radar-ingestion:"})
  void localComposeGivesEachJvmTheInstancesTwoCpus(String service) {
    String compose = read(Path.of("..", "docker-compose.yml"));
    String block = compose.substring(compose.indexOf("\n  " + service) + 1);
    block = block.substring(0, block.indexOf("\n\n"));

    // A t3.micro has two vCPUs. The JVM, Netty and the JIT size their threads and pools from the
    // processors they see, so a laptop with twelve measures a different program.
    assertThat(block).contains("cpus: 2");
  }

  private static String read(Path path) {
    try {
      return Files.readString(path, StandardCharsets.UTF_8);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
