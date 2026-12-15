package com.advancedxptracker;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.Value;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;

/**
 * What the panel shows for one player and one period.
 *
 * <p>A period is a calendar period in the time zone of the player's computer: a day from
 * midnight, a week from Monday, a month from the 1st or a year from 1 Jan. It is the one that holds today, or a whole number of periods before it. It is
 * clipped to the days from the start of the player to today. Its gain is the numbers at its end
 * minus the numbers at the start of its first day, which on the start day are the first lookup.</p>
 */
@Value
class PlayerView
{
	enum Span
	{
		DAY(Period.ofDays(1)),
		WEEK(Period.ofWeeks(1)),
		MONTH(Period.ofMonths(1)),
		YEAR(Period.ofYears(1));

		private final Period length;

		Span(Period length)
		{
			this.length = length;
		}

		/** The first day of the calendar period that is the given number of periods before the one that holds today. */
		LocalDate first(LocalDate today, int back)
		{
			LocalDate first;
			switch (this)
			{
				case WEEK:
					first = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
					break;
				case MONTH:
					first = today.withDayOfMonth(1);
					break;
				case YEAR:
					first = today.withDayOfYear(1);
					break;
				default:
					first = today;
			}
			return first.minus(length.multipliedBy(back));
		}

		/** The last day of the calendar period that starts on the given day. */
		LocalDate last(LocalDate first)
		{
			return first.plus(length).minusDays(1);
		}
	}

	String name;
	HiscoreEndpoint type;
	Span period;
	/** How many periods before the one that holds today. */
	int back;
	/** The first day of the period, or the start of the player when that is later. Today for a player with no history. */
	LocalDate first;
	/** The last day of the period, or today when that is earlier. */
	LocalDate last;
	/** Whether the period before this one ends on or after the start of the player, so that it can be shown. */
	boolean earlier;
	/** The newest numbers, with the newest ranks. Empty when the player has never been looked up. */
	Snapshot latest;
	/** The numbers at the start of the first day, or the start of the player, with no ranks. Null with no history. */
	@Nullable
	Snapshot start;
	/** The numbers at the end of the last day. The newest numbers for the period that ends today. */
	Snapshot end;
	/** The gain of each entry in the period. Only entries that changed are in it. */
	Map<HiscoreSkill, Long> gains;

	/**
	 * The entries that changed in the period, the overall entry left out: the skills, the bosses,
	 * the clues, then the other activities, each from the largest gain down.
	 */
	List<HiscoreSkill> changed()
	{
		return changed(gains);
	}

	/** The entries of the gains in the order of {@link #changed()}. */
	static List<HiscoreSkill> changed(Map<HiscoreSkill, Long> gains)
	{
		return gains.keySet().stream()
			.filter(skill -> skill != HiscoreSkill.OVERALL)
			.sorted(Comparator.comparingInt(PlayerView::group).thenComparing(skill -> -gains.get(skill)))
			.collect(Collectors.toList());
	}

	static boolean isClue(HiscoreSkill skill)
	{
		return skill.name().startsWith("CLUE_SCROLL_");
	}

	private static int group(HiscoreSkill skill)
	{
		switch (skill.getType())
		{
			case SKILL:
				return 0;
			case BOSS:
				return 1;
			default:
				return isClue(skill) ? 2 : 3;
		}
	}

	static PlayerView of(SnapshotStore store, String name, HiscoreEndpoint type, Span period, int back, LocalDate today) throws IOException
	{
		LocalDate from = period.first(today, back);
		LocalDate to = period.last(from);
		LocalDate since = store.since(name);
		LocalDate tracked = since == null ? today : since;
		LocalDate first = tracked.isAfter(from) ? tracked : from;
		LocalDate last = to.isAfter(today) ? today : to;
		Snapshot latest = store.latest(name);
		// A member of the group can start after a period that another member reaches back to.
		Snapshot start = since == null || first.isAfter(last) ? null : store.asOf(name, first);
		Snapshot end = back == 0 ? latest : store.asOf(name, last.plusDays(1));
		end = end == null ? Snapshot.EMPTY : end;
		return new PlayerView(name, type, period, back, first, last, tracked.isBefore(from),
			latest == null ? Snapshot.EMPTY : latest, start, end, start == null ? Collections.emptyMap() : end.minus(start));
	}
}
