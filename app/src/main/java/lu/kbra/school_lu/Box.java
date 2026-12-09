package lu.kbra.school_lu;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public record Box(int index, String name, Rect bounds, List<String> tags, List<Rect> subtractions) {
    private static final Pattern LAST_NUMBER = Pattern.compile("(\\d+)(?!.*\\d)", Pattern.DOTALL);

    public Box {
        tags = List.copyOf(tags);
        subtractions = List.copyOf(subtractions);
    }

    public static Box next(List<Box> boxes, Rect bounds) {
        Box previous = boxes.stream().max(java.util.Comparator.comparingInt(Box::index)).orElse(null);
        int index = previous == null ? 1 : Math.incrementExact(previous.index);
        String name = previous == null ? "" : previous.name;
        var number = LAST_NUMBER.matcher(name);
        if (number.find()) {
            String incremented = new BigInteger(number.group()).add(BigInteger.ONE).toString();
            name = name.substring(0, number.start())
                    + "0".repeat(Math.max(0, number.group().length() - incremented.length()))
                    + incremented + name.substring(number.end());
        } else {
            name = name.isBlank() ? "Question " + index : name + " " + index;
        }
        return new Box(index, name, bounds, List.of(), List.of());
    }

    public Box withBounds(Rect rect, int subtraction) {
        if (subtraction < 0) {
            return new Box(index, name, rect, tags, subtractions);
        }
        var updated = new ArrayList<>(subtractions);
        updated.set(subtraction, rect);
        return new Box(index, name, bounds, tags, updated);
    }
}
