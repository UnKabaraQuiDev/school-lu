package lu.kbra.school_lu.generator;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.generator.PageHtml.Document;

final class ReuseTable {
	private static final Comparator<Session> ORDER = Comparator.comparing(Session::section)
			.thenComparing(Session::subject)
			.thenComparing(Session::year)
			.thenComparingInt((final Session s) -> switch (s.season()) {
			case "SUMMER", "ETE" -> 6;
			case "SEPTEMBER", "SEPT" -> 9;
			default -> 99;
			})
			.thenComparing(Session::subtype)
			.thenComparing(Session::part);

	private static final class Node {
		final Set<Session> neighbours = new HashSet<>();
		final Set<Document> requested = EnumSet.noneOf(Document.class);
		final Set<Document> checked = EnumSet.noneOf(Document.class);
	}

	private final Map<Session, Node> nodes = new HashMap<>();
	private final Map<Session, String> tables = new HashMap<>();

	void connect(final Session child, final String source) {
		final String[] fields = source.split(":", -1);
		if (fields.length != 7) {
			throw new IllegalArgumentException("Invalid SourceExam: " + source);
		}
		final Session parent = new Session(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]);
		PageHtml.check(parent);
		final Document type = Document.valueOf(fields[6].toUpperCase(Locale.ROOT));
		final Node from = this.nodes.computeIfAbsent(parent, k -> new Node());
		final Node to = this.nodes.computeIfAbsent(child, k -> new Node());
		from.neighbours.add(child);
		to.neighbours.add(parent);
		from.requested.add(type);
		to.checked.add(type);
	}

	void markSources(final Session s, final Set<Document> documents) {
		final Node node = this.nodes.get(s);
		if (node != null) {
			node.requested.stream().filter(documents::contains).forEach(node.checked::add);
		}
	}

	// Include document-only neighbours so that every link in a rendered table has a destination.
	void includeRelated(final Set<Session> pages, final Set<Session> available) {
		this.nodes.values().forEach(node -> node.neighbours.retainAll(available));
		final var queue = new ArrayDeque<>(pages);
		while (!queue.isEmpty()) {
			final Node node = this.nodes.get(queue.remove());
			if (node != null) {
				node.neighbours.stream().filter(pages::add).forEach(queue::add);
			}
		}
	}

	String render(final Session current) {
		if (!this.nodes.containsKey(current)) {
			return "";
		}
		if (this.tables.containsKey(current)) {
			return this.tables.get(current);
		}
		// All pages in a connected group share the same table and relative link depth.
		final var group = new HashSet<Session>();
		final var columns = EnumSet.noneOf(Document.class);
		final var queue = new ArrayDeque<Session>();
		queue.add(current);
		while (!queue.isEmpty()) {
			final Session next = queue.remove();
			if (group.add(next)) {
				final Node node = this.nodes.get(next);
				columns.addAll(node.requested);
				queue.addAll(node.neighbours);
			}
		}
		if (group.stream().allMatch(s -> s.section().equals(current.section()))) {
			group.forEach(s -> this.tables.put(s, ""));
			return "";
		}
		final StringBuilder html = new StringBuilder("""

				<div class="overflow-x-auto">
				<table class="min-w-full text-sm border-collapse">
				    <thead>
				        <tr class="border-b">
				            <th class="text-left px-3 py-2" data-i18n="exam">Exam</th>
				""");
		for (final Document column : columns) {
			html.append("\n            <th class=\"text-center px-3 py-2\">\n                ")
					.append(column)
					.append("\n            </th>\n");
		}
		html.append("\n        </tr>\n    </thead>\n    <tbody>\n");
		for (final Session s : group.stream().sorted(ReuseTable.ORDER).toList()) {
			html.append("""

					        <tr class="border-b">
					            <td class="px-3 py-2 whitespace-nowrap">

					                <a class="underline" href="../../../../%1$s/">%1$s</a>
					                <span>/</span>
					                <a class="underline" href="../../../../%1$s/%2$s/">%2$s</a>
					                <span>/</span>
					                <a class="underline" href="../../../../%1$s/%2$s/%3$s/">%3$s</a>
					                <span>/</span>
					                <a class="underline" href="../../../../%1$s/%2$s/%3$s/%4$s/">%4$s</a>

					            </td>
					""".formatted(s.section(), s.subject(), s.year(), PageHtml.slug(s)));
			for (final Document column : columns) {
				html.append("\n            <td class=\"text-center px-3 py-2\">\n                ")
						.append(this.nodes.get(s).checked.contains(column) ? "✅" : "❌")
						.append("\n            </td>\n");
			}
			html.append("\n        </tr>\n");
		}
		final String result = html.append("\n    </tbody>\n</table>\n</div>\n").toString();
		group.forEach(s -> this.tables.put(s, result));
		return result;
	}
}
