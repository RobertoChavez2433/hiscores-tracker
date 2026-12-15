package com.advancedxptracker;

import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Runs on {@code old-data.json}, a file in the format of the old versions with made-up players.
 * Its second row holds every key that the old versions knew. The other rows hold only the entries
 * that the tests read: two hiscores rows on one UTC day, a row taken from the game, and a player
 * with only rows from the game.
 */
public class OldDataFileTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();
	private final Settings settings = new Settings();
	private File oldFile;
	private File dir;
	private Filepath storeDir;

	@Before
	public void setUp()
	{
		oldFile = new File(folder.getRoot(), OldDataFile.NAME);
		dir = new File(folder.getRoot(), "hiscores-tracker");
		storeDir = Filepath.Unchecked.getRooted(dir.toPath());
	}

	@Test
	public void aUserWhoUpdatesKeepsTheHistoryAndTheTrackedNames() throws IOException
	{
		copyRecordedFile();
		settings.set(Tracker.ROSTER_KEY + "iron friend", "IRONMAN");

		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);

		assertEquals(Map.of(
			Tracker.ROSTER_KEY + "Test Player", "NORMAL",
			Tracker.ROSTER_KEY + "Iron Friend", "IRONMAN",
			Tracker.ROSTER_KEY + "Own Account", "NORMAL"), settings.values);
		SnapshotStore store = store();
		Snapshot latest = Objects.requireNonNull(store.latest("Test Player"));
		assertEquals(20_003_000L, latest.get(HiscoreSkill.ATTACK).getExperience());
		assertEquals(103, latest.get(HiscoreSkill.BARROWS_CHESTS).getLevel());
		assertEquals(20_007, latest.get(HiscoreSkill.ATTACK).getRank());

		Map<HiscoreSkill, Long> gains = latest.minus(store.asOf("Test Player", LocalDate.parse("2026-11-02")));
		assertEquals(Long.valueOf(2_000), gains.get(HiscoreSkill.ATTACK));
		assertEquals(Long.valueOf(3), gains.get(HiscoreSkill.BARROWS_CHESTS));
		assertEquals(Long.valueOf(2_000), gains.get(HiscoreSkill.OVERALL));
		assertEquals(3, gains.size());

		assertEquals(5_000_000L, store.latest("Iron Friend").get(HiscoreSkill.ATTACK).getExperience());
		assertNull(store.latest("Own Account"));
	}

	@Test
	public void theLastHiscoresRowOfEachUtcDayIsKeptAndRowsFromTheGameAreSkipped() throws IOException
	{
		copyRecordedFile();
		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);

		SnapshotStore store = store();
		assertNull(store.asOf("Test Player", LocalDate.parse("2026-10-31")));
		assertEquals("the first day migrated is the start", LocalDate.parse("2026-11-01"), store.since("Test Player"));
		assertEquals(20_001_000L, store.asOf("Test Player", LocalDate.parse("2026-11-01")).get(HiscoreSkill.ATTACK).getExperience());
		assertEquals(20_001_000L, store.asOf("Test Player", LocalDate.parse("2026-11-02")).get(HiscoreSkill.ATTACK).getExperience());
		assertEquals(20_001_000L, store.asOf("Test Player", LocalDate.parse("2026-11-03")).get(HiscoreSkill.ATTACK).getExperience());
	}

	@Test
	public void everyKeyOfTheOldVersionsThatRuneLiteKnowsIsMoved() throws IOException
	{
		copyRecordedFile();
		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);

		// 113 old keys, less two unranked entries and four that RuneLite does not list:
		// Grid Points, Deadman Points and the two legacy Bounty Hunter entries.
		Snapshot latest = Objects.requireNonNull(store().latest("Test Player"));
		assertEquals(107, latest.entries().size());
		assertEquals(31, latest.get(HiscoreSkill.CLUE_SCROLL_ALL).getLevel());
		assertTrue(latest.entries().containsKey(HiscoreSkill.CHAMBERS_OF_XERIC_CHALLENGE_MODE));
		assertTrue(latest.entries().containsKey(HiscoreSkill.SOUL_WARS_ZEAL));
	}

	@Test
	public void theMoveRunsOnceAndKeepsTheOldFile() throws IOException
	{
		copyRecordedFile();
		byte[] original = Files.readAllBytes(oldFile.toPath());
		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);

		File migrated = new File(folder.getRoot(), OldDataFile.NAME + ".migrated");
		assertFalse(oldFile.exists());
		assertTrue(Arrays.equals(original, Files.readAllBytes(migrated.toPath())));

		long written = new File(dir, "test_player.json").lastModified();
		int writes = settings.writes;
		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);
		assertEquals(written, new File(dir, "test_player.json").lastModified());
		assertEquals(writes, settings.writes);
	}

	@Test
	public void aUserWithNoOldFileHasNothingToMove() throws IOException
	{
		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);
		assertFalse(dir.exists());
	}

	@Test
	public void anUnreadableOldFileIsSetAsideAndNotReadAgain() throws IOException
	{
		Files.write(oldFile.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));

		OldDataFile.migrate(oldFile, storeDir, gson, settings, ZoneOffset.UTC);
		assertTrue(settings.values.isEmpty());
		assertFalse(oldFile.exists());
		assertTrue(new File(folder.getRoot(), OldDataFile.NAME + ".migrated").exists());
	}

	private SnapshotStore store()
	{
		return new SnapshotStore(storeDir, gson, Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC));
	}

	private void copyRecordedFile() throws IOException
	{
		try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("old-data.json")))
		{
			Files.copy(in, oldFile.toPath());
		}
	}
}
