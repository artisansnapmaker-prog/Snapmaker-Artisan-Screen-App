package fabscreen.platform.base.obico;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Suppresses replayed or excessively frequent cloud commands before they reach the machine.
 */
public final class ObicoCommandGate {
    public enum Decision {
        ALLOWED,
        DUPLICATE,
        RATE_LIMITED
    }

    private static final long DEDUP_WINDOW_MILLIS = 30_000L;
    private static final long PER_COMMAND_RATE_LIMIT_MILLIS = 2_000L;
    private static final int MAX_FINGERPRINTS = 64;

    private final LinkedHashMap<String, Long> fingerprints = new LinkedHashMap<>();
    private final long[] lastAcceptedByType = new long[ObicoRemoteCommand.Type.values().length];

    public synchronized Decision evaluate(ObicoRemoteCommand command, long nowMillis) {
        if (command == null) {
            return Decision.DUPLICATE;
        }
        long now = Math.max(0L, nowMillis);
        prune(now);
        // Only commands that carry a server-assigned id can be recognised as replays. Obico
        // normally sends pause/cancel without an id, so a content hash would make a user's
        // second, deliberate "Cancel" within the window indistinguishable from a replay and
        // silently drop it.
        boolean replayable = !isEmpty(command.getServerId());
        if (replayable) {
            Long seenAt = fingerprints.get(command.getFingerprint());
            if (seenAt != null && now - seenAt < DEDUP_WINDOW_MILLIS) {
                return Decision.DUPLICATE;
            }
        }

        int typeIndex = command.getType().ordinal();
        long lastAccepted = lastAcceptedByType[typeIndex];
        if (lastAccepted > 0L && now - lastAccepted < PER_COMMAND_RATE_LIMIT_MILLIS) {
            // Do not remember a rate-limited command: it was never executed, so a retry after
            // the rate-limit interval must be allowed.
            return Decision.RATE_LIMITED;
        }

        if (replayable) {
            fingerprints.put(command.getFingerprint(), now);
            trim();
        }
        lastAcceptedByType[typeIndex] = now;
        return Decision.ALLOWED;
    }

    public synchronized void reset() {
        fingerprints.clear();
        for (int index = 0; index < lastAcceptedByType.length; index++) {
            lastAcceptedByType[index] = 0L;
        }
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private void prune(long nowMillis) {
        Iterator<Map.Entry<String, Long>> iterator = fingerprints.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Long> entry = iterator.next();
            if (nowMillis - entry.getValue() >= DEDUP_WINDOW_MILLIS) {
                iterator.remove();
            }
        }
    }

    private void trim() {
        while (fingerprints.size() > MAX_FINGERPRINTS) {
            Iterator<String> iterator = fingerprints.keySet().iterator();
            if (!iterator.hasNext()) {
                return;
            }
            iterator.next();
            iterator.remove();
        }
    }
}
