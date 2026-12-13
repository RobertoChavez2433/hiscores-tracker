package com.advancedxptracker;

import java.io.IOException;
import java.time.LocalDate;
import java.time.Period;
import java.util.Collections;
import java.util.Map;
import lombok.Value;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;

/**
 * What the panel shows for one player and one period.
 *
 * <p>A period is a run of UTC days that ends today, or a whole number of periods before today. Its
 * gain is the numbers at its end minus the numbers at the start of its first day. A period with no
 * row before its first day has no gain, because its start is not known.</p>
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
	/** The newest numbers, with the newest ranks. Empty when the player has never been looked up. */
	Snapshot latest;
	/** The gain of each entry in the period. Only entries that changed are in it. */
	Map<HiscoreSkill, Long> gains;
	/** Whether a row is older than the period, so that an earlier period can show a gain. */
	boolean earlier;

	static PlayerView of(SnapshotStore store, String name, HiscoreEndpoint type, Span period, int back, LocalDate today) throws IOException
	{
		LocalDate last = period.last(today, back);
		LocalDate first = period.first(last);
		Snapshot latest = store.latest(name);
		Snapshot start = store.asOf(name, first);
		Snapshot end = back == 0 ? latest : store.asOf(name, last.plusDays(1));
		Map<HiscoreSkill, Long> gains = start == null || end == null ? Collections.emptyMap() : end.minus(start);
		return new PlayerView(name, type, period, back, first, last, latest == null ? Snapshot.EMPTY : latest, gains, start != null);
	}
}
