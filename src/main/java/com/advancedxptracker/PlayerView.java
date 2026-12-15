package com.advancedxptracker;

import java.io.IOException;
import java.time.LocalDate;
import java.time.Period;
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
 * <p>A period is a run of UTC days that ends today, or a whole number of periods before today. Its
 * gain is the numbers at its end minus the numbers at the start of its first day, or at the start
 * of the player when the period holds it.</p>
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

		/** The last day of the period that is the given number of periods before the one that ends today. */
		LocalDate last(LocalDate today, int back)
		{
			return today.minus(length.multipliedBy(back));
		}

		/** The first day of the period that ends on the given day. */
		LocalDate first(LocalDate last)
		{
			return last.minus(length).plusDays(1);
		}
	}

	String name;
	HiscoreEndpoint type;
	Span period;
	/** How many periods before the one that ends today. */
	int back;
	LocalDate first;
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
		LocalDate last = period.last(today, back);
		LocalDate first = period.first(last);
		LocalDate since = store.since(name);
		Snapshot latest = store.latest(name);
		Snapshot start = since == null ? null : store.asOf(name, since.isAfter(first) ? since : first);
		Snapshot end = back == 0 ? latest : store.asOf(name, last.plusDays(1));
		end = end == null ? Snapshot.EMPTY : end;
		return new PlayerView(name, type, period, back, first, last, since != null && since.isBefore(first),
			latest == null ? Snapshot.EMPTY : latest, start, end, start == null ? Collections.emptyMap() : end.minus(start));
	}
}
