package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreResult;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SnapshotStoreTest
{
	private static final String PLAYER = "Test Player";

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();
	private final MovableClock clock = new MovableClock("2026-12-12T10:00:00Z");
	private File dir;

	@Before
	public void setUp()
	{
		dir = new File(folder.getRoot(), "hiscores-tracker");
	}

	@Test
	public void recordedSnapshotIsReadBackAfterANewStart() throws IOException
	{
		Snapshot snapshot = snapshot(1000, 50_000L, 12);
		assertTrue(store().record(PLAYER, snapshot));

		Snapshot read = store().latest(PLAYER);
		assertEquals(snapshot, read);
		assertEquals(new Skill(1000, 42, 50_000L), Objects.requireNonNull(read).get(HiscoreSkill.ATTACK));
		assertEquals(new Skill(1500, 12, -1), read.get(HiscoreSkill.BRUTUS));
	}

	@Test
	public void nothingIsWrittenWhenTheNumbersAreTheSameAsTheLastRow() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		File file = onlyFile();
		Files.delete(file.toPath());

		clock.set("2026-12-13T10:00:00Z");
		assertFalse(store.record(PLAYER, snapshot(1000, 50_000L, 12)));
		assertFalse(file.exists());
		assertEquals(0, Objects.requireNonNull(dir.list()).length);
	}

	@Test
	public void aChangeOfRankAloneWritesNothingButIsShown() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		Files.delete(onlyFile().toPath());

		clock.set("2026-12-13T10:00:00Z");
		assertFalse(store.record(PLAYER, snapshot(1200, 50_000L, 12)));
		assertEquals(0, Objects.requireNonNull(dir.list()).length);
		assertEquals(1200, Objects.requireNonNull(store.latest(PLAYER).get(HiscoreSkill.ATTACK)).getRank());
	}

	@Test
	public void aRowHoldsOnlyWhatChangedSinceTheRowBefore() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-13T10:00:00Z");
		store.record(PLAYER, snapshot(990, 50_000L, 13));

		JsonObject second = rowsOnDisk().getAsJsonObject("2026-12-13");
		assertEquals(1, second.size());
		assertEquals("13", second.get("BRUTUS").toString());
		assertEquals(snapshot(990, 50_000L, 13), store().latest(PLAYER));
	}

	@Test
	public void anEntryMissingFromALookupKeepsItsLastValue() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		Map<HiscoreSkill, Skill> onlyAttack = new EnumMap<>(HiscoreSkill.class);
		onlyAttack.put(HiscoreSkill.ATTACK, new Skill(900, 44, 60_000L));
		store.record(PLAYER, new Snapshot(onlyAttack));

		assertEquals(new Skill(1500, 12, -1), store().latest(PLAYER).get(HiscoreSkill.BRUTUS));
	}

	@Test
	public void levelsAreNotStoredButComeBackFromTheXp() throws IOException
	{
		Map<HiscoreSkill, Skill> skills = new EnumMap<>(HiscoreSkill.class);
		skills.put(HiscoreSkill.OVERALL, new Skill(5000, 1500, 20_000_000L));
		skills.put(HiscoreSkill.SAILING, new Skill(7000, 45, 61_512L));
		skills.put(HiscoreSkill.ATTACK, new Skill(100, 99, 200_000_000L));
		Snapshot snapshot = new Snapshot(skills);
		store().record(PLAYER, snapshot);

		JsonObject row = rowsOnDisk().getAsJsonObject("2026-12-12");
		assertEquals("[1500,20000000]", row.get("OVERALL").toString());
		assertEquals("61512", row.get("SAILING").toString());
		assertEquals(snapshot, store().latest(PLAYER));
	}

	@Test
	public void aYearOfDailyGainsOfAFullyRankedPlayerStaysSmall() throws IOException
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		for (HiscoreSkill skill : HiscoreSkill.values())
		{
			entries.put(skill, skill.getType() == HiscoreSkillType.SKILL || skill == HiscoreSkill.OVERALL
				? new Skill(250_000, 99, 13_034_431L) : new Skill(250_000, 500, -1));
		}
		HiscoreSkill[] all = HiscoreSkill.values();
		SnapshotStore store = store();
		for (int day = 0; day < 365; day++)
		{
			clock.set(Instant.parse("2026-01-01T12:00:00Z").plusSeconds(day * 86_400L).toString());
			for (HiscoreSkill skill : all)
			{
				Skill old = entries.get(skill);
				entries.put(skill, new Skill(old.getRank() - 50, old.getLevel(), old.getExperience()));
			}
			for (int gain = 0; gain < 8; gain++)
			{
				HiscoreSkill skill = all[(day * 8 + gain) % all.length];
				Skill old = entries.get(skill);
				entries.put(skill, Snapshot.value(skill, old) == old.getExperience()
					? new Skill(old.getRank(), old.getLevel(), old.getExperience() + 25_000)
					: new Skill(old.getRank(), old.getLevel() + 3, -1));
			}
			assertTrue(store.record(PLAYER, new Snapshot(entries)));
		}

		long bytes = onlyFile().length();
		assertTrue("A year took " + bytes + " bytes", bytes < 100_000);
		assertEquals(365, rowsOnDisk().size());
		assertEquals(new Snapshot(entries).entries().keySet(), store().latest(PLAYER).entries().keySet());
	}

	@Test
	public void aSecondChangeOnTheSameUtcDayReplacesTheRowOfThatDay() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-12T23:59:59Z");
		store.record(PLAYER, snapshot(990, 51_000L, 12));
		assertEquals(1, rowsOnDisk().size());

		clock.set("2026-12-13T00:00:00Z");
		store.record(PLAYER, snapshot(980, 52_000L, 12));
		JsonObject rows = rowsOnDisk();
		assertEquals(2, rows.size());
		assertEquals(51_000L, rows.getAsJsonObject("2026-12-12").get("ATTACK").getAsLong());
		assertEquals(52_000L, rows.getAsJsonObject("2026-12-13").get("ATTACK").getAsLong());
	}

	@Test
	public void entriesThatTheHiscoresDoNotRankAreNotStored() throws IOException
	{
		store().record(PLAYER, snapshot(1000, 50_000L, 12));
		JsonObject row = rowsOnDisk().getAsJsonObject("2026-12-12");
		assertEquals(2, row.size());
		assertFalse(row.has("ZULRAH"));
		assertFalse(row.has("WOODCUTTING"));
	}

	@Test
	public void namesThatTheGameTreatsAsOneShareAFile() throws IOException
	{
		store().record("Test Player", snapshot(1000, 50_000L, 12));
		assertEquals(snapshot(1000, 50_000L, 12), store().latest("test_player"));
		assertArrayEquals(new String[]{"test_player.json"}, dir.list());
	}

	@Test
	public void aPlayerNamedAfterADeviceOfWindowsStillHasAFile() throws IOException
	{
		store().record("Con", snapshot(1000, 50_000L, 12));
		assertEquals(snapshot(1000, 50_000L, 12), store().latest("con"));
		assertArrayEquals(new String[]{"con_.json"}, dir.list());

		store().forget("Con");
		assertArrayEquals(new String[0], dir.list());
	}

	@Test
	public void aPlayerWithNoFileHasNoLatestSnapshot() throws IOException
	{
		assertNull(store().latest(PLAYER));
		assertFalse(dir.exists());
	}

	@Test
	public void aNameThatIsNotAPlayerNameIsRefused() throws IOException
	{
		for (String name : new String[]{"../evil", "", "a/b", "thirteenchars"})
		{
			try
			{
				store().latest(name);
			}
			catch (IllegalArgumentException expected)
			{
				continue;
			}
			throw new AssertionError("Accepted " + name);
		}
	}

	@Test
	public void anUnreadableFileIsMovedAsideAndNotLost() throws IOException
	{
		Files.createDirectories(dir.toPath());
		File file = new File(dir, "test_player.json");
		Files.write(file.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));

		assertNull(store().latest(PLAYER));
		assertTrue(new File(dir, "test_player.json.bad").exists());
	}

	@Test
	public void aFileWithADayOrANumberThatCannotBeReadIsMovedAsideAndTheNextLookupIsKept() throws IOException
	{
		Files.createDirectories(dir.toPath());
		File file = new File(dir, "test_player.json");
		for (String json : new String[]{
			"{\"days\":{\"yesterday\":{\"ATTACK\":1000}}}",
			"{\"days\":{\"2026-12-11\":{\"ATTACK\":\"lots\"}}}",
			"{\"days\":{\"2026-12-11\":null}}",
			"{\"start\":{\"day\":\"nope\",\"numbers\":{}},\"days\":{\"2026-12-11\":{\"ATTACK\":1000}}}"})
		{
			Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
			SnapshotStore store = store();

			assertTrue(json, store.record(PLAYER, snapshot(1000, 50_000L, 12)));
			assertEquals(json, snapshot(1000, 50_000L, 12), store().latest(PLAYER));
			assertTrue(json, new File(dir, "test_player.json.bad").delete());
		}
	}

	@Test
	public void aNameThatRuneLiteNoLongerKnowsIsSkipped() throws IOException
	{
		Files.createDirectories(dir.toPath());
		Files.write(new File(dir, "test_player.json").toPath(),
			"{\"ranks\":{\"ATTACK\":1000,\"GONE_BOSS\":5},\"days\":{\"2026-12-11\":{\"ATTACK\":50000,\"GONE_BOSS\":7}}}".getBytes(StandardCharsets.UTF_8));

		Snapshot read = Objects.requireNonNull(store().latest(PLAYER));
		assertEquals(1, read.entries().size());
	}

	@Test
	public void aGainOfOnlyKillsOrCluesShowsInThePeriod() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-13T10:00:00Z");
		Map<HiscoreSkill, Skill> next = new EnumMap<>(snapshot(990, 50_000L, 14).entries());
		next.put(HiscoreSkill.CLUE_SCROLL_HARD, new Skill(40_000, 3, -1));
		store.record(PLAYER, new Snapshot(next));

		SnapshotStore restarted = store();
		Map<HiscoreSkill, Long> gains = restarted.latest(PLAYER).minus(restarted.asOf(PLAYER, LocalDate.parse("2026-12-13")));
		Map<HiscoreSkill, Long> expected = new EnumMap<>(HiscoreSkill.class);
		expected.put(HiscoreSkill.BRUTUS, 2L);
		expected.put(HiscoreSkill.CLUE_SCROLL_HARD, 3L);
		assertEquals(expected, gains);
	}

	@Test
	public void aRowFromLaterInTheDayIsNeverTheBaseline() throws IOException
	{
		SnapshotStore store = store();
		clock.set("2026-12-10T22:00:00Z");
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-12T00:30:00Z");
		store.record(PLAYER, snapshot(1000, 51_000L, 12));
		clock.set("2026-12-12T20:00:00Z");
		store.record(PLAYER, snapshot(1000, 53_000L, 12));

		assertEquals(unranked(50_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-12")));
		assertEquals(unranked(50_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-11")));
		assertEquals(3_000L, (long) store.latest(PLAYER).minus(store.asOf(PLAYER, LocalDate.parse("2026-12-12"))).get(HiscoreSkill.ATTACK));
		assertEquals(unranked(53_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-13")));
	}

	@Test
	public void theFirstLookupIsKeptAsTheStartForGood() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-12T20:00:00Z");
		store.record(PLAYER, snapshot(1000, 53_000L, 12));
		clock.set("2026-12-13T09:00:00Z");
		store.record(PLAYER, snapshot(1000, 54_000L, 12));

		SnapshotStore restarted = store();
		assertEquals(LocalDate.parse("2026-12-12"), restarted.since(PLAYER));
		assertEquals(unranked(50_000L, 12), restarted.asOf(PLAYER, LocalDate.parse("2026-12-12")));
		assertEquals(unranked(53_000L, 12), restarted.asOf(PLAYER, LocalDate.parse("2026-12-13")));
		assertNull(restarted.asOf(PLAYER, LocalDate.parse("2026-12-11")));
		assertNull(restarted.since("someone_else"));
		assertNull(restarted.asOf("someone_else", LocalDate.parse("2026-12-13")));
	}

	@Test
	public void aFileWrittenBeforeTheStartWasKeptStartsAtItsFirstRow() throws IOException
	{
		Files.createDirectories(dir.toPath());
		Files.write(new File(dir, "test_player.json").toPath(),
			"{\"ranks\":{\"ATTACK\":1000},\"days\":{\"2026-12-10\":{\"ATTACK\":50000},\"2026-12-11\":{\"ATTACK\":51000}}}"
				.getBytes(StandardCharsets.UTF_8));

		SnapshotStore store = store();
		assertEquals(LocalDate.parse("2026-12-10"), store.since(PLAYER));
		assertEquals(50_000L, store.asOf(PLAYER, LocalDate.parse("2026-12-10")).get(HiscoreSkill.ATTACK).getExperience());

		store.record(PLAYER, snapshot(1000, 52_000L, 12));
		assertEquals("a write keeps that start", LocalDate.parse("2026-12-10"), store().since(PLAYER));
	}

	@Test
	public void anEntryTheBaseDidNotRankCountsFromZeroUnlessItIsASkill()
	{
		Map<HiscoreSkill, Skill> base = new EnumMap<>(HiscoreSkill.class);
		base.put(HiscoreSkill.ATTACK, new Skill(1000, 42, 50_000L));
		Map<HiscoreSkill, Skill> now = new EnumMap<>(base);
		now.put(HiscoreSkill.ZULRAH, new Skill(90_000, 7, -1));
		now.put(HiscoreSkill.SAILING, new Skill(1_900_000, 45, 61_512L));

		Map<HiscoreSkill, Long> gains = new Snapshot(now).minus(new Snapshot(base));
		assertEquals(Collections.singletonMap(HiscoreSkill.ZULRAH, 7L), gains);
	}

	@Test
	public void theYearViewHasAFullYearAndOlderRowsGo() throws IOException
	{
		LocalDate first = LocalDate.parse("2025-11-01");
		LocalDate today = LocalDate.parse("2026-12-12");
		SnapshotStore store = store();
		for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1))
		{
			clock.set(day + "T12:00:00Z");
			store.record(PLAYER, snapshot(1000, xpOn(first, day), 12));
		}

		LocalDate yearStart = today.minusYears(1);
		SnapshotStore restarted = store();
		assertEquals(unranked(xpOn(first, yearStart.minusDays(1)), 12), restarted.asOf(PLAYER, yearStart));
		assertEquals(366L * 1_000, (long) restarted.latest(PLAYER).minus(restarted.asOf(PLAYER, yearStart)).get(HiscoreSkill.ATTACK));
		assertEquals(snapshot(1000, xpOn(first, today), 12), restarted.latest(PLAYER));

		JsonObject rows = rowsOnDisk();
		assertEquals(367, rows.size());
		assertTrue(rows.has(yearStart.minusDays(1).toString()));
		assertFalse(rows.has(yearStart.minusDays(2).toString()));
		assertEquals(2, rows.getAsJsonObject(yearStart.minusDays(1).toString()).size());
		assertEquals("the start moves to the folded row", yearStart.minusDays(1), restarted.since(PLAYER));
		assertEquals(restarted.asOf(PLAYER, yearStart), restarted.asOf(PLAYER, yearStart.minusDays(1)));
	}

	@Test
	public void aRemovedPlayerLeavesNothingOnDisk() throws IOException
	{
		SnapshotStore store = store();
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		store.record("other", snapshot(2000, 70_000L, 3));
		Files.write(new File(dir, "test_player.json.bad").toPath(), new byte[]{1});

		store.forget("TEST PLAYER");

		assertArrayEquals(new String[]{"other.json"}, dir.list());
		assertNull(store.latest(PLAYER));
		assertNull(store().latest(PLAYER));
		assertEquals(snapshot(2000, 70_000L, 3), store().latest("other"));
	}

	private static long xpOn(LocalDate first, LocalDate day)
	{
		return 50_000L + 1_000L * ChronoUnit.DAYS.between(first, day);
	}

	@Test
	public void aDayBeginsAtMidnightInTheZoneOfTheClock() throws IOException
	{
		// 21:00 on 12 December in New York is already 13 December in UTC.
		MovableClock newYork = new MovableClock("2026-12-13T02:00:00Z", ZoneId.of("America/New_York"));
		SnapshotStore store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
		store.record(PLAYER, snapshot(1000, 50_000L, 12));
		newYork.set("2026-12-13T04:30:00Z");
		store.record(PLAYER, snapshot(1000, 60_000L, 12));
		newYork.set("2026-12-13T05:30:00Z");
		store.record(PLAYER, snapshot(1000, 70_000L, 12));

		JsonObject rows = rowsOnDisk();
		assertEquals(2, rows.size());
		assertEquals("60000", rows.getAsJsonObject("2026-12-12").get("ATTACK").toString());
		assertEquals("70000", rows.getAsJsonObject("2026-12-13").get("ATTACK").toString());
		assertEquals(unranked(60_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-13")));
	}

	@Test
	public void aRowDatedAfterTodayIsReadAsARowOfToday() throws IOException
	{
		// Earlier versions kept UTC days, so a lookup at 21:00 in New York was written on 13 December.
		store().record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-13T02:00:00Z");
		store().record(PLAYER, snapshot(1000, 60_000L, 12));

		MovableClock newYork = new MovableClock("2026-12-13T03:00:00Z", ZoneId.of("America/New_York"));
		SnapshotStore store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
		assertEquals(snapshot(1000, 60_000L, 12), store.latest(PLAYER));
		store.record(PLAYER, snapshot(1000, 70_000L, 12));

		assertEquals(snapshot(1000, 70_000L, 12), store.latest(PLAYER));
		assertEquals(unranked(50_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-12")));
		newYork.set("2026-12-14T03:00:00Z");
		assertEquals(unranked(70_000L, 12), store.asOf(PLAYER, LocalDate.parse("2026-12-13")));
	}

	@Test
	public void aStartDatedAfterTodayIsReadAsToday() throws IOException
	{
		// Earlier versions kept UTC days, so a player first looked up at 21:00 in New York started on 13 December.
		clock.set("2026-12-13T02:00:00Z");
		store().record(PLAYER, snapshot(1000, 50_000L, 12));

		MovableClock newYork = new MovableClock("2026-12-13T03:00:00Z", ZoneId.of("America/New_York"));
		SnapshotStore store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
		LocalDate today = LocalDate.parse("2026-12-12");
		assertEquals(today, store.since(PLAYER));
		store.record(PLAYER, snapshot(1000, 60_000L, 12));

		PlayerView day = PlayerView.of(store, PLAYER, HiscoreEndpoint.NORMAL, PlayerView.Span.DAY, 0, today);
		assertEquals(today, day.getFirst());
		assertEquals(today, day.getLast());
		assertEquals(Long.valueOf(10_000L), day.getGains().get(HiscoreSkill.ATTACK));
	}

	@Test
	public void aClockThatGoesBackLosesNoHistory() throws IOException
	{
		SnapshotStore store = store();
		for (int day = 1; day <= 10; day++)
		{
			clock.set(String.format("2026-12-%02dT12:00:00Z", day));
			store.record(PLAYER, snapshot(1000, 50_000L + day * 1000, 12));
		}

		// The clock goes back five days, then years, as after a reset of the computer.
		clock.set("2026-12-05T12:00:00Z");
		assertTrue(store().record(PLAYER, snapshot(1000, 70_000L, 12)));
		clock.set("2020-01-01T00:00:00Z");
		assertTrue(store().record(PLAYER, snapshot(1000, 80_000L, 12)));

		clock.set("2026-12-11T12:00:00Z");
		SnapshotStore after = store();
		for (int day = 2; day <= 10; day++)
		{
			assertEquals("day " + day, 50_000L + (day - 1) * 1000, after.asOf(PLAYER, LocalDate.of(2026, 12, day)).get(HiscoreSkill.ATTACK).getExperience());
		}
		assertEquals(Long.valueOf(1000L), day(after, LocalDate.parse("2026-12-11"), 3).get(HiscoreSkill.ATTACK));
		// The lookups of the wrong clock came after the 10th, and are on it.
		assertEquals(Long.valueOf(21_000L), day(after, LocalDate.parse("2026-12-11"), 1).get(HiscoreSkill.ATTACK));
		assertEquals(80_000L, after.latest(PLAYER).get(HiscoreSkill.ATTACK).getExperience());
		assertEquals(LocalDate.parse("2026-12-01"), after.since(PLAYER));
		assertTrue(rowsOnDisk().keySet().containsAll(java.util.Arrays.asList("2026-12-01", "2026-12-06", "2026-12-10")));
	}

	@Test
	public void aClockSetAheadOnceDoesNotStopTheFile() throws IOException
	{
		SnapshotStore store = store();
		for (int day = 1; day <= 5; day++)
		{
			clock.set(String.format("2026-12-%02dT12:00:00Z", day));
			store.record(PLAYER, snapshot(1000, 50_000L + day * 1000, 12));
		}
		clock.set("2026-12-20T12:00:00Z");
		store().record(PLAYER, snapshot(1000, 60_000L, 12));
		for (int day = 6; day <= 10; day++)
		{
			clock.set(String.format("2026-12-%02dT12:00:00Z", day));
			store().record(PLAYER, snapshot(1000, 60_000L + day * 1000, 12));
		}

		SnapshotStore after = store();
		assertEquals(70_000L, after.latest(PLAYER).get(HiscoreSkill.ATTACK).getExperience());
		// Until the 20th, the lookups join the row of the 20th: the week still counts them.
		assertEquals(Long.valueOf(15_000L), PlayerView.of(after, PLAYER, HiscoreEndpoint.NORMAL, PlayerView.Span.WEEK, 0, LocalDate.parse("2026-12-10")).getGains().get(HiscoreSkill.ATTACK));

		// When the day of the row from the future comes, a lookup writes that day as it really is.
		clock.set("2026-12-20T12:00:00Z");
		store().record(PLAYER, snapshot(1000, 75_000L, 12));
		clock.set("2026-12-21T12:00:00Z");
		assertEquals(75_000L, store().latest(PLAYER).get(HiscoreSkill.ATTACK).getExperience());
	}

	@Test
	public void aClockSetYearsAheadFoldsNothing() throws IOException
	{
		SnapshotStore store = store();
		for (int day = 1; day <= 5; day++)
		{
			clock.set(String.format("2026-12-%02dT12:00:00Z", day));
			store.record(PLAYER, snapshot(1000, 50_000L + day * 1000, 12));
		}
		// Several days of play with the clock years ahead.
		clock.set("2030-01-01T12:00:00Z");
		store().record(PLAYER, snapshot(1000, 58_000L, 12));
		clock.set("2030-01-02T12:00:00Z");
		store().record(PLAYER, snapshot(1000, 59_000L, 12));
		clock.set("2030-01-03T12:00:00Z");
		store().record(PLAYER, snapshot(1000, 60_000L, 12));

		clock.set("2026-12-06T12:00:00Z");
		SnapshotStore after = store();
		assertEquals(LocalDate.parse("2026-12-01"), after.since(PLAYER));
		assertEquals(unranked(52_000L, 12), after.asOf(PLAYER, LocalDate.parse("2026-12-03")));
		assertEquals(60_000L, after.latest(PLAYER).get(HiscoreSkill.ATTACK).getExperience());
	}

	@Test
	public void aFileThatCannotBeWrittenIsStillRead() throws IOException
	{
		clock.set("2026-12-13T02:00:00Z");
		store().record(PLAYER, snapshot(1000, 50_000L, 12));
		assertTrue(dir.setWritable(false));
		try
		{
			MovableClock newYork = new MovableClock("2026-12-13T03:00:00Z", ZoneId.of("America/New_York"));
			SnapshotStore store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
			assertEquals(LocalDate.parse("2026-12-12"), store.since(PLAYER));
			assertEquals(50_000L, store.latest(PLAYER).get(HiscoreSkill.ATTACK).getExperience());
		}
		finally
		{
			assertTrue(dir.setWritable(true));
		}
	}

	@Test
	public void aRowOfTomorrowIsWrittenOnTodayAtOnceAndItsGainStaysOnThatDay() throws IOException
	{
		// Earlier versions kept UTC days: 09:00 and 21:00 in New York on 12 December are on the 12th and the 13th.
		clock.set("2026-12-12T14:00:00Z");
		store().record(PLAYER, snapshot(1000, 50_000L, 12));
		clock.set("2026-12-13T02:00:00Z");
		store().record(PLAYER, snapshot(1000, 60_000L, 12));

		// The update at 22:00, and no more XP that evening.
		MovableClock newYork = new MovableClock("2026-12-13T03:00:00Z", ZoneId.of("America/New_York"));
		LocalDate twelfth = LocalDate.parse("2026-12-12");
		SnapshotStore store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
		assertEquals(Long.valueOf(10_000L), day(store, twelfth, 0).get(HiscoreSkill.ATTACK));
		assertEquals(Collections.singleton("2026-12-12"), rowsOnDisk().keySet());

		newYork.set("2026-12-13T15:00:00Z");
		store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork);
		LocalDate thirteenth = LocalDate.parse("2026-12-13");
		assertEquals(Collections.emptyMap(), day(store, thirteenth, 0));
		assertEquals(Long.valueOf(10_000L), day(store, thirteenth, 1).get(HiscoreSkill.ATTACK));
		assertEquals(twelfth, store.since(PLAYER));
	}

	@Test
	public void aStartOfTomorrowStaysOnTodayTheNextDay() throws IOException
	{
		clock.set("2026-12-13T02:00:00Z");
		store().record(PLAYER, snapshot(1000, 50_000L, 12));

		MovableClock newYork = new MovableClock("2026-12-13T03:00:00Z", ZoneId.of("America/New_York"));
		assertEquals(LocalDate.parse("2026-12-12"), new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork).since(PLAYER));
		newYork.set("2026-12-13T15:00:00Z");
		assertEquals(LocalDate.parse("2026-12-12"), new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, newYork).since(PLAYER));
	}

	private Map<HiscoreSkill, Long> day(SnapshotStore store, LocalDate today, int back) throws IOException
	{
		return PlayerView.of(store, PLAYER, HiscoreEndpoint.NORMAL, PlayerView.Span.DAY, back, today).getGains();
	}

	private String onDisk() throws IOException
	{
		return new String(Files.readAllBytes(onlyFile().toPath()), StandardCharsets.UTF_8);
	}

	private SnapshotStore store()
	{
		return new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), gson, clock);
	}

	private File onlyFile()
	{
		File[] files = Objects.requireNonNull(dir.listFiles());
		assertEquals(1, files.length);
		return files[0];
	}

	private JsonObject rowsOnDisk() throws IOException
	{
		return gson.fromJson(new String(Files.readAllBytes(onlyFile().toPath()), StandardCharsets.UTF_8), JsonObject.class)
			.getAsJsonObject("days");
	}

	/** A baseline, which holds no ranks, because only the newest rank is kept. */
	private static Snapshot unranked(long attackXp, long brutusKills)
	{
		return snapshot(1, attackXp, brutusKills).withRanks(Collections.emptyMap());
	}

	/** A lookup answer as RuneLite gives it: a skill, a boss with its kills in the level, and unranked entries. */
	private static Snapshot snapshot(int attackRank, long attackXp, long brutusKills)
	{
		Map<HiscoreSkill, Skill> skills = new EnumMap<>(HiscoreSkill.class);
		skills.put(HiscoreSkill.ATTACK, new Skill(attackRank, Experience.getLevelForXp((int) attackXp), attackXp));
		skills.put(HiscoreSkill.BRUTUS, new Skill(1500, (int) brutusKills, -1));
		skills.put(HiscoreSkill.ZULRAH, new Skill(-1, -1, -1));
		skills.put(HiscoreSkill.WOODCUTTING, new Skill(-1, 1, -1));
		return Snapshot.of(new HiscoreResult(PLAYER, skills));
	}
}
