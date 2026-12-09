package local.edt.navigator.pin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.osgi.service.prefs.BackingStoreException;

final class PinStore {
    record Pin(List<String> path, String label) {
        Pin {
            path = List.copyOf(path);
        }

        String project() {
            return path.get(0);
        }

        Target target() {
            return new Target(project(), path.get(path.size() - 1));
        }
    }

    private record Target(String project, String objectKey) {}
    private record Entry(String id, Pin pin) {}

    private final IEclipsePreferences prefs;
    private final Map<Target, Entry> entries = new LinkedHashMap<>();
    private final Map<String, List<Pin>> projects = new HashMap<>();
    private final List<Runnable> listeners = new ArrayList<>();

    PinStore(IEclipsePreferences prefs) throws BackingStoreException {
        this.prefs = prefs;
        for (String id : prefs.keys()) {
            try {
                List<String> fields = decode(prefs.get(id, ""));
                if (fields.size() >= 3) {
                    Pin pin = new Pin(fields.subList(1, fields.size()), fields.get(0));
                    entries.put(pin.target(), new Entry(id, pin));
                }
            } catch (IllegalArgumentException ex) {
                // A damaged entry must not prevent the workspace's other pins from loading.
            }
        }
        indexProjects();
    }

    static PinStore open() throws BackingStoreException {
        IEclipsePreferences root = InstanceScope.INSTANCE.getNode("local.edt.navigator.pin");
        return new PinStore((IEclipsePreferences) root.node("pins"));
    }

    List<Pin> all() {
        return entries.values().stream().map(Entry::pin).toList();
    }

    List<Pin> inProject(String project) {
        return projects.getOrDefault(project, List.of());
    }

    int size() {
        return entries.size();
    }

    boolean containsTarget(String project, String key) {
        return entries.containsKey(new Target(project, key));
    }

    boolean contains(Pin pin) {
        return entries.containsKey(pin.target());
    }

    boolean shouldPin(List<Pin> selection) {
        return selection.stream().anyMatch(pin -> !contains(pin));
    }

    void addListener(Runnable listener) {
        listeners.add(listener);
    }

    void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    void change(Collection<Pin> selection, boolean add) throws BackingStoreException {
        List<Entry> changed = new ArrayList<>();
        for (Pin pin : selection) {
            Entry existing = entries.get(pin.target());
            if (add && existing == null) {
                Entry entry = new Entry(UUID.randomUUID().toString(), pin);
                entries.put(pin.target(), entry);
                prefs.put(entry.id(), encode(pin));
                changed.add(entry);
            } else if (!add && existing != null) {
                entries.remove(pin.target());
                prefs.remove(existing.id());
                changed.add(existing);
            }
        }
        if (changed.isEmpty()) {
            return;
        }
        try {
            prefs.flush();
        } catch (BackingStoreException ex) {
            for (Entry entry : changed) {
                if (add) {
                    entries.remove(entry.pin().target());
                    prefs.remove(entry.id());
                } else {
                    entries.put(entry.pin().target(), entry);
                    prefs.put(entry.id(), encode(entry.pin()));
                }
            }
            throw ex;
        }
        indexProjects();
        List.copyOf(listeners).forEach(Runnable::run);
    }

    private void indexProjects() {
        projects.clear();
        for (Entry entry : entries.values()) {
            Pin pin = entry.pin();
            projects.computeIfAbsent(pin.project(), project -> new ArrayList<>()).add(pin);
        }
    }

    private static String encode(Pin pin) {
        List<String> fields = new ArrayList<>();
        fields.add(pin.label());
        fields.addAll(pin.path());
        return String.join(".", fields.stream()
                .map(field -> Base64.getUrlEncoder().encodeToString(field.getBytes(StandardCharsets.UTF_8)))
                .toList());
    }

    private static List<String> decode(String value) {
        List<String> fields = new ArrayList<>();
        for (String field : value.split("\\.", -1)) {
            fields.add(new String(Base64.getUrlDecoder().decode(field), StandardCharsets.UTF_8));
        }
        return fields;
    }
}
