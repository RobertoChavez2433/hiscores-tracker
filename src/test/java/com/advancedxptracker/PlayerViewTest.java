package com.advancedxptracker;

import com.google.gson.Gson;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Collections;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerViewTest
{
	private static final String PLAYER = "Test Player";
	private static final LocalDate TODAY = LocalDate.parse("2026-12-12");

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final MovableClock clock = new MovableClock("2026-12-12T10:00:00Z");
	private SnapshotStore store;

	@Before
	public void setUp()
	{
		store = new SnapshotStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), new Gson(), clock);
	}

	@Test
	public void theGainOfAWeekIsTheLatestMinusTheLastRowBeforeItsMonday() throws IOException
	{
		record("2026-12-05", 10_000);
		record("2026-12-06", 12_000);
		record("2026-12-12", 15_000);

		PlayerView week = view(PlayerView.Span.WEEK, 0);

		assertEquals(LocalDate.parse("2026-12-07"), week.getFirst());
		assertEquals(TODAY, week.getLast());
		assertEquals(Collections.singletonMap(HiscoreSkill.ATTACK, 3_000L), week.getGains());
		assertEquals(15_000, week.getLatest().get(HiscoreSkill.ATTACK).getExperience());
		assertTrue(week.isEarlier());
	}

	@Test
	public void anEarlierPeriodEndsWhereTheNextOneStarts() throws IOException
	{
		record("2026-11-28", 10_000);
		record("2026-12-01", 12_000);
		record("2026-12-08", 15_000);

		PlayerView week = view(PlayerView.Span.WEEK, 1);

		assertEquals(LocalDate.parse("2026-11-30"), week.getFirst());
		assertEquals(LocalDate.parse("2026-12-06"), week.getLast());
		assertEquals(Collections.singletonMap(HiscoreSkill.ATTACK, 2_000L), week.getGains());
		assertEquals("the newest numbers stay those of today", 15_000, week.getLatest().get(HiscoreSkill.ATTACK).getExperience());
		assertEquals(12_000, week.getEnd().get(HiscoreSkill.ATTACK).getExperience());
		assertTrue(week.isEarlier());
	}

	@Test
	public void aPeriodIsClippedToTheStartOfThePlayer() throws IOException
	{
		record("2026-11-28", 10_000);
		record("2026-12-08", 15_000);

		PlayerView year = view(PlayerView.Span.YEAR, 0);
		assertEquals(LocalDate.parse("2026-11-28"), year.getFirst());
		assertEquals(Collections.singletonMap(HiscoreSkill.ATTACK, 5_000L), year.getGains());
		assertFalse(year.isEarlier());

		PlayerView november = view(PlayerView.Span.MONTH, 1);
		assertEquals(LocalDate.parse("2026-11-28"), november.getFirst());
		assertEquals(LocalDate.parse("2026-11-30"), november.getLast());
		assertEquals(Collections.emptyMap(), november.getGains());
		assertFalse(november.isEarlier());
		assertTrue(view(PlayerView.Span.MONTH, 0).isEarlier());
	}

	@Test
	public void periodsAreCalendarPeriods()
	{
		LocalDate friday = LocalDate.parse("2027-01-01");
		assertEquals(LocalDate.parse("2026-12-28"), PlayerView.Span.WEEK.first(friday, 0));
		assertEquals(LocalDate.parse("2026-12-21"), PlayerView.Span.WEEK.first(friday, 1));
		assertEquals(LocalDate.parse("2027-01-03"), PlayerView.Span.WEEK.last(PlayerView.Span.WEEK.first(friday, 0)));
		assertEquals(LocalDate.parse("2026-02-01"), PlayerView.Span.MONTH.first(LocalDate.parse("2026-03-31"), 1));
		assertEquals(LocalDate.parse("2026-02-28"), PlayerView.Span.MONTH.last(LocalDate.parse("2026-02-01")));
		assertEquals(LocalDate.parse("2025-01-01"), PlayerView.Span.YEAR.first(friday, 2));
		assertEquals(LocalDate.parse("2026-12-31"), PlayerView.Span.DAY.first(friday, 1));
	}

	@Test
	public void aPeriodThatHoldsTheStartCountsFromTheFirstLookup() throws IOException
	{
		record("2026-12-12", 10_000);
		clock.set("2026-12-12T20:00:00Z");
		store.record(PLAYER, attack(14_000));

		PlayerView day = view(PlayerView.Span.DAY, 0);
		assertEquals(Collections.singletonMap(HiscoreSkill.ATTACK, 4_000L), day.getGains());
		assertFalse(day.isEarlier());
		PlayerView week = view(PlayerView.Span.WEEK, 0);
		assertEquals(Collections.singletonMap(HiscoreSkill.ATTACK, 4_000L), week.getGains());
		assertFalse("no period before the one that holds the start", week.isEarlier());
	}

	@Test
	public void aPlayerNeverLookedUpHasNoNumbers() throws IOException
	{
		PlayerView day = view(PlayerView.Span.DAY, 0);

		assertTrue(day.getLatest().isEmpty());
		assertEquals(Collections.emptyMap(), day.getGains());
		assertEquals(TODAY, view(PlayerView.Span.YEAR, 0).getFirst());
		assertFalse(view(PlayerView.Span.YEAR, 0).isEarlier());
	}

	private PlayerView view(PlayerView.Span period, int back) throws IOException
	{
		return PlayerView.of(store, PLAYER, HiscoreEndpoint.NORMAL, period, back, TODAY);
	}

	private void record(String day, long attackXp) throws IOException
	{
		clock.set(day + "T12:00:00Z");
		store.record(PLAYER, attack(attackXp));
		clock.set("2026-12-12T10:00:00Z");
	}

	private static Snapshot attack(long xp)
	{
		return new Snapshot(Collections.singletonMap(HiscoreSkill.ATTACK, new Skill(1000, Experience.getLevelForXp((int) xp), xp)));
	}
}
