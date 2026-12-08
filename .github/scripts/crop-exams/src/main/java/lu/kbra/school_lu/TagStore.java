package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public final class TagStore {
    private final Path file;

    public TagStore(Path exams) {
        file = exams.resolve(".tags-cache");
    }

    public List<String> read() throws IOException {
        return lines().stream().map(TagStore::tag).filter(value -> !value.isEmpty()).distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    public void update(Collection<String> additions, String removal) throws IOException {
        var lines = new ArrayList<>(lines());
        boolean changed = removal != null && lines.removeIf(line -> tag(line).equals(removal));
        List<String> existing = lines.stream().map(TagStore::tag).toList();
        for (String value : additions.stream().sorted(Comparator.naturalOrder()).toList()) {
            if (!existing.contains(value)) {
                lines.add(value + "=");
                changed = true;
            }
        }
        if (!changed) {
            return;
        }
        Path temp = Files.createTempFile(file.getParent(), ".crop-tags-", ".tmp");
        try {
            Files.write(temp, lines);
            CropExport.replace(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private List<String> lines() throws IOException {
        return Files.exists(file) ? Files.readAllLines(file) : List.of();
    }

    private static String tag(String line) {
        int equals = line.indexOf('=');
        return equals < 0 || line.stripLeading().startsWith("#") ? "" : line.substring(0, equals).strip();
    }
}
