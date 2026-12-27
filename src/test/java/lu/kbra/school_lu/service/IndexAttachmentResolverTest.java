package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.db.data.ExamAttachmentData;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;
import lu.kbra.school_lu.db.table.ExamPartTable;

class IndexAttachmentResolverTest {

	private static final String KEY = "CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT";
	private final ExamPartTable parts = mock(ExamPartTable.class);
	private final ExamAttachmentTable attachments = mock(ExamAttachmentTable.class);
	private final IndexAttachmentResolver resolver = new IndexAttachmentResolver(this.parts, this.attachments);

	@Test
	void existingPdfKeepsItsPartEvenWhenAnotherLinkedPartHasTheSameName() {
		final ExamAttachmentData existing = new ExamAttachmentData(7L,
				ExamAttachmentType.STATEMENT,
				"exams/original.pdf",
				"VFRENCH",
				LocalDate.of(2019, 9, 23));
		existing.setId(42L);
		when(this.attachments.loadUniqueIfExists(new ExamAttachmentData(existing.getLocation()))).thenReturn(Optional.of(existing));
		when(this.attachments.update(existing)).thenReturn(existing);

		assertSame(existing, this.resolver.canonical(KEY, "VFRENCH", ExamAttachmentType.STATEMENT, "exams/original.pdf"));

		assertEquals(42L, existing.getId());
		assertEquals(7L, existing.getExamPartId());
		assertEquals(KEY, existing.getIndexKey());
		assertEquals("VFRENCH", existing.getLanguage());
		assertEquals(LocalDate.of(2019, 9, 23), existing.getUsageDate());
		verifyNoInteractions(this.parts);
		verify(this.attachments, never()).insert(any(ExamAttachmentData.class));
	}

	@Test
	void symlinkResolvesTheCanonicalKeyWithoutChangingItsDocument() {
		final ExamAttachmentData canonical = new ExamAttachmentData(7L, ExamAttachmentType.STATEMENT, "exams/original.pdf");
		canonical.setIndexKey(KEY);
		when(this.attachments.byIndexKey(KEY)).thenReturn(Optional.of(canonical));

		assertSame(canonical, this.resolver.source(KEY).orElseThrow());

		assertEquals("exams/original.pdf", canonical.getLocation());
		verifyNoInteractions(this.parts);
		verify(this.attachments, never()).update(any(ExamAttachmentData.class));
		verify(this.attachments, never()).insert(any(ExamAttachmentData.class));
	}

	@Test
	void renamedPdfKeepsItsIdAndPart() {
		final ExamAttachmentData existing = new ExamAttachmentData(7L, ExamAttachmentType.STATEMENT, "exams/old.pdf");
		existing.setId(42L);
		existing.setIndexKey(KEY);
		when(this.attachments.loadUniqueIfExists(new ExamAttachmentData("exams/new.pdf"))).thenReturn(Optional.empty());
		when(this.attachments.byIndexKey(KEY)).thenReturn(Optional.of(existing));
		when(this.attachments.update(existing)).thenReturn(existing);

		assertSame(existing, this.resolver.canonical(KEY, "VFRENCH", ExamAttachmentType.STATEMENT, "exams/new.pdf"));

		assertEquals(42L, existing.getId());
		assertEquals(7L, existing.getExamPartId());
		assertEquals("exams/new.pdf", existing.getLocation());
		verifyNoInteractions(this.parts);
	}

	@Test
	void newDocumentUsesCanonicalPartMappingInsteadOfSharedExamName() {
		when(this.attachments.loadUniqueIfExists(new ExamAttachmentData("exams/new.pdf"))).thenReturn(Optional.empty());
		when(this.attachments.byIndexKey(KEY)).thenReturn(Optional.empty());
		when(this.attachments.partIdByIndexKeyLike("CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:%")).thenReturn(Optional.of(7L));
		when(this.attachments.insert(any(ExamAttachmentData.class))).thenAnswer(call -> call.getArgument(0));

		final ExamAttachmentData inserted = this.resolver.canonical(KEY, "VFRENCH", ExamAttachmentType.STATEMENT, "exams/new.pdf");

		assertEquals(7L, inserted.getExamPartId());
		assertEquals(KEY, inserted.getIndexKey());
		assertEquals("exams/new.pdf", inserted.getLocation());
		verifyNoInteractions(this.parts);
	}

	@Test
	void repeatedCanonicalRowDoesNotWrite() {
		final ExamAttachmentData existing = new ExamAttachmentData(7L, ExamAttachmentType.STATEMENT, "exams/original.pdf");
		existing.setIndexKey(KEY);
		when(this.attachments.loadUniqueIfExists(new ExamAttachmentData(existing.getLocation()))).thenReturn(Optional.of(existing));

		assertSame(existing, this.resolver.canonical(KEY, "VFRENCH", ExamAttachmentType.STATEMENT, existing.getLocation()));

		verifyNoInteractions(this.parts);
		verify(this.attachments, never()).insert(any(ExamAttachmentData.class));
		verify(this.attachments, never()).update(any(ExamAttachmentData.class));
	}
}
