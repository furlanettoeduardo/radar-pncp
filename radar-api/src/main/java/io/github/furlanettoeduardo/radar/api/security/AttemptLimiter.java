package io.github.furlanettoeduardo.radar.api.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * At most so many attempts per key in a window that starts with the first one.
 *
 * <p>In memory, because there is one instance; a restart forgets, which costs an attacker nothing
 * worth having. The number of keys is bounded, since the keys are whatever strangers type: the
 * oldest makes room. An attempt is counted before it is made, so parallel guesses cannot outrun the
 * count.
 */
final class AttemptLimiter {

  private record Window(Instant endsAt, int attempts) {}

  private final int limit;
  private final Duration window;
  private final int maxKeys;
  private final Clock clock;
  private final Map<String, Window> windows = new LinkedHashMap<>();

  AttemptLimiter(int limit, Duration window, int maxKeys, Clock clock) {
    this.limit = limit;
    this.window = window;
    this.maxKeys = maxKeys;
    this.clock = clock;
  }

  /** Counts an attempt, or says how long to wait before the next one is allowed. */
  synchronized Optional<Duration> tryAttempt(String key) {
    Instant now = clock.instant();
    Window current = windows.get(key);
    if (current == null || !current.endsAt().isAfter(now)) {
      windows.remove(key); // re-inserted at the end, so insertion order is the order of expiry
      makeRoom();
      windows.put(key, new Window(now.plus(window), 1));
      return Optional.empty();
    }
    if (current.attempts() >= limit) {
      return Optional.of(Duration.between(now, current.endsAt()));
    }
    windows.put(key, new Window(current.endsAt(), current.attempts() + 1));
    return Optional.empty();
  }

  synchronized void clear(String key) {
    windows.remove(key);
  }

  synchronized int size() {
    return windows.size();
  }

  private void makeRoom() {
    Iterator<String> oldest = windows.keySet().iterator();
    while (windows.size() >= maxKeys && oldest.hasNext()) {
      oldest.next();
      oldest.remove();
    }
  }
}
