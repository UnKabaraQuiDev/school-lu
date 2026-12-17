package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OcrBatchTest {
	@Test
	void overlapsDifferentFilesButSerializesManualRescans(@TempDir Path root) throws Exception {
		final Path first = Files.createFile(root.resolve("first.pdf"));
		final Path second = Files.createFile(root.resolve("second.pdf"));
		final Path third = Files.createFile(root.resolve("third.pdf"));
		final var files = List.of(first, second, third);
		final var cache = new SortedList(root, files);
		final var updates = new LinkedBlockingQueue<OcrBatch.Update>();
		final var started = new CountDownLatch(2);
		final var releaseFirst = new CountDownLatch(1);
		final var releaseSecond = new CountDownLatch(1);
		final var box = new ExamOcr.Box(0, 0, 0, 1, .2);
		final var batch = new OcrBatch(cache, updates::add, 2, (file, selection, season) -> {
			if (selection != null)
				return new ExamOcr.Result("2024-06-05", selection, "", null);
			started.countDown();
			if (file.equals(first))
				releaseFirst.await();
			if (file.equals(second))
				releaseSecond.await();
			return new ExamOcr.Result("2024-06-04", null, "CA", null);
		});
		try {
			SwingUtilities.invokeAndWait(() -> batch.start(files));
			assertTrue(started.await(5, TimeUnit.SECONDS));
			SwingUtilities.invokeAndWait(() -> batch.rerun(first, ExamOcr.Field.DATE, box));
			releaseSecond.countDown();
			assertEquals(second, updates.poll(5, TimeUnit.SECONDS).file());
			final var thirdUpdate = updates.poll(5, TimeUnit.SECONDS);
			assertEquals(third, thirdUpdate.file());
			assertFalse(thirdUpdate.finished());
			SwingUtilities.invokeAndWait(() -> assertEquals(List.of(second, third), batch.completed(files)));
			releaseFirst.countDown();
			final var automatic = updates.poll(5, TimeUnit.SECONDS);
			assertFalse(automatic.finished());
			assertTrue(automatic.message().contains("1 left"));
			final var manual = updates.poll(5, TimeUnit.SECONDS);
			assertTrue(manual.finished());
			assertEquals(ExamOcr.Field.DATE, manual.field());
			assertEquals("2024-06-05", manual.result().date());
			assertEquals("CA", manual.result().sections());
			final var reopened = new SortedList(root, files);
			for (final Path pdf : files)
				assertEquals(cache.result(pdf), reopened.result(pdf));
		} finally {
			batch.stop();
			batch.awaitStop();
		}
	}

	@Test
	void stoppingInterruptsAllWorkersAndDiscardsQueuedWork(@TempDir Path root) throws Exception {
		final var files = List.of(root.resolve("a.pdf"), root.resolve("b.pdf"), root.resolve("c.pdf"));
		final var started = new CountDownLatch(2);
		final var interrupted = new AtomicInteger();
		final var updates = new LinkedBlockingQueue<OcrBatch.Update>();
		final var batch = new OcrBatch(new SortedList(root, files), updates::add, 2, (file, selection, season) -> {
			started.countDown();
			try {
				Thread.sleep(10000);
			} catch (InterruptedException ex) {
				interrupted.incrementAndGet();
				throw ex;
			}
			return ExamOcr.Result.EMPTY;
		});
		try {
			SwingUtilities.invokeAndWait(() -> batch.start(files));
			assertTrue(started.await(5, TimeUnit.SECONDS));
		} finally {
			batch.stop();
			batch.awaitStop();
		}
		assertEquals(2, interrupted.get());
		assertTrue(updates.isEmpty());
	}
}
