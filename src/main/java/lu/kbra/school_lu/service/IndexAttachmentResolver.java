package lu.kbra.school_lu.service;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.data.ExamSeason;
import lu.kbra.school_lu.data.ExamType;
import lu.kbra.school_lu.db.data.ExamAttachmentData;
import lu.kbra.school_lu.db.data.ExamPartData;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;
import lu.kbra.school_lu.db.table.ExamPartTable;

/** Resolves real documents separately from the symlink references in the indexes. */
public final class IndexAttachmentResolver {

	private final ExamPartTable parts;
	private final ExamAttachmentTable attachments;
	private final Map<String, Long> canonicalParts = new HashMap<>();

	public IndexAttachmentResolver(final ExamPartTable parts, final ExamAttachmentTable attachments) {
		this.parts = parts;
		this.attachments = attachments;
	}

	public static String key(
			final String section,
			final String subject,
			final int year,
			final ExamSeason season,
			final ExamType subtype,
			final String name,
			final ExamAttachmentType qualifier) {
		return String.join(":",
				section,
				subject,
				Integer.toString(year),
				season.name(),
				subtype.name(),
				name == null ? "" : name,
				qualifier.name());
	}

	public Optional<ExamAttachmentData> source(final String reference) {
		final String[] tokens = reference.split(":", -1);
		if (tokens.length != 7) {
			throw new IllegalArgumentException("Invalid source reference: " + reference);
		}
		return this.attachments.byIndexKey(key(tokens[0],
				tokens[1],
				Integer.parseInt(tokens[2]),
				Objects.requireNonNull(ExamSeason.fromCsv(tokens[3]), "Unknown source season"),
				ExamType.valueOf(tokens[4]),
				tokens[5],
				ExamAttachmentType.valueOf(tokens[6])));
	}

	public ExamAttachmentData
			canonical(final String indexKey, final String name, final ExamAttachmentType qualifier, final String location) {
		// A path identifies exactly one real PDF. Never combine it with other unique keys using OR.
		ExamAttachmentData existing = this.attachments.loadUniqueIfExists(new ExamAttachmentData(location))
				.or(() -> this.attachments.byIndexKey(indexKey))
				.orElse(null);
		final String partKey = indexKey.substring(0, indexKey.lastIndexOf(':'));
		if (existing == null) {
			final Long partId = this.canonicalParts.computeIfAbsent(partKey, ignored -> {
				final String pattern = partKey.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + ":%";
				return this.attachments.partIdByIndexKeyLike(pattern).orElseGet(() -> this.parts.insert(new ExamPartData(name)).getId());
			});
			existing = new ExamAttachmentData(partId, qualifier, location);
			existing.setIndexKey(indexKey);
			return this.attachments.insert(existing);
		}
		this.canonicalParts.put(partKey, existing.getExamPartId());
		if (!Objects.equals(existing.getLocation(), location) || !Objects.equals(existing.getIndexKey(), indexKey)) {
			existing.setLocation(location);
			existing.setIndexKey(indexKey);
			return this.attachments.update(existing);
		}
		return existing;
	}
}
