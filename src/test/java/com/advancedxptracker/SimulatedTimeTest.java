package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import javax.imageio.ImageIO;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.ui.laf.RuneLiteLAF;
import net.runelite.client.util.Filepath;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static com.advancedxptracker.Panels.GREY_SQUARES;
import static com.advancedxptracker.Panels.click;
import static com.advancedxptracker.Panels.paint;
import static com.advancedxptracker.Panels.range;
import static com.advancedxptracker.Panels.settle;
import static com.advancedxptracker.Panels.texts;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Plays a year and a half of lookups for four players through the real tracker and store, with
 * no login, and checks the periods against an oracle that keeps every lookup.
 *
 * <p>The players start on different days. Some days have no login, some have a refresh later in
 * the day, and the days before a new week, month or year have a lookup just before and just after
 * midnight UTC. The tracker and the store are made again every three weeks, as a restart of the
 * client. At set days the panel is painted to {@code build/periods}.</p>
 *
 * <p>Each day, the period that holds today is checked for every player and every length, and the
 * one before it too around the turn of a week or a month. Every four weeks, and on the last day,
 * every period back to the start is checked. Checking every period back on every day reads the
 * files some 700,000 times, which takes minutes.</p>
 */
public class SimulatedTimeTest
{
	private static final Instant SCHEDULER_START = Instant.parse("2026-12-12T10:00:00Z");
	private static final LocalDate FIRST_DAY = LocalDate.parse("2026-12-13");
	private static final int DAYS = 540;
	private static final int RESTART_EVERY = 21;
	private static final int SWEEP_EVERY = 28;
	/** The days on which the panel is painted: the first day, the second, a week in, a month in, and past a year. */
	private static final List<Integer> PAINTED = Arrays.asList(0, 1, 7, 31, 400, DAYS - 1);
	private static final HiscoreSkill[] SKILLS = {HiscoreSkill.ATTACK, HiscoreSkill.SLAYER, HiscoreSkill.FARMING};
	private static final HiscoreSkill[] SCORES = {HiscoreSkill.ZULRAH, HiscoreSkill.VORKATH, HiscoreSkill.CLUE_SCROLL_ALL};
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter DAY_OF_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Random random = new Random(20261214);
	private final ManualScheduler scheduler = new ManualScheduler();
	private final Hiscores hiscores = new Hiscores(scheduler);
	private final Settings settings = new Settings();
	private final AdvancedXpTrackerConfig config = folded -> { };
	private final List<Player> players = Arrays.asList(
		new Player("Ash", 0), new Player("Birch", 3), new Player("Cedar", 45), new Player("Dogwood", 200));
	private SnapshotStore store;
	private Tracker tracker;
	private int checks;

	@BeforeClass
	public static void lookAndFeel()
	{
		RuneLiteLAF.setup();
	}

	@Test
	public void aYearAndAHalfOfSimulatedPlayMatchesTheOracleForEveryPeriod() throws Exception
	{
		players.forEach(player -> hiscores.made.put(player.key(), player::lookup));
		restart();
		for (int day = 0; day < DAYS; day++)
		{
			LocalDate date = FIRST_DAY.plusDays(day);
			if (day > 0 && day % RESTART_EVERY == 0)
			{
				restart();
			}
			play(day, date);
			check(day, date);
			if (PAINTED.contains(day))
			{
				paintAndCheck(date);
			}
		}
		assertTrue("the fold of rows older than a year was played", players.get(0).since.isAfter(FIRST_DAY));
		assertTrue("checked " + checks, checks > 10_000);
	}

	/** The lookups of one day: a login on most days, sometimes a refresh, and a lookup on each side of midnight before a new period. */
	private void play(int day, LocalDate date)
	{
		boolean edge = isEdge(date.plusDays(1));
		boolean newPlayer = players.stream().anyMatch(player -> player.startDay == day);
		if (day == 0 || newPlayer || edge || isEdge(date) || random.nextInt(10) < 8)
		{
			at(date, isEdge(date) ? LocalTime.of(0, 5) : LocalTime.of(8 + random.nextInt(6), random.nextInt(60)));
			tracker.start(players.get(0).name, HiscoreEndpoint.NORMAL);
			for (Player player : players)
			{
				if (player.startDay == day && day > 0)
				{
					tracker.add(player.name, HiscoreEndpoint.NORMAL);
				}
			}
			scheduler.runAll();
			if (random.nextInt(10) < 3)
			{
				at(date, LocalTime.of(16 + random.nextInt(4), random.nextInt(60)));
				tracker.refreshAll();
				scheduler.runAll();
			}
		}
		if (edge)
		{
			at(date, LocalTime.of(23, 50));
			tracker.refreshAll();
			scheduler.runAll();
		}
	}

	/** The periods of every tracked player, from the one that holds today back as far as the day calls for. */
	private void check(int day, LocalDate today) throws IOException
	{
		boolean last = day == DAYS - 1;
		boolean sweep = last || day % SWEEP_EVERY == SWEEP_EVERY - 1;
		int turn = isEdge(today) || isEdge(today.plusDays(1)) ? 1 : 0;
		for (Player player : players)
		{
			if (player.since == null)
			{
				continue;
			}
			for (PlayerView.Span period : PlayerView.Span.values())
			{
				int deepest = period == PlayerView.Span.DAY ? (last ? Integer.MAX_VALUE : turn) : sweep ? Integer.MAX_VALUE : turn;
				for (int back = 0; ; back++)
				{
					Expected expected = player.expected(period, back, today);
					PlayerView view = PlayerView.of(store, player.name, HiscoreEndpoint.NORMAL, period, back, today);
					String what = player.name + " " + period + " back " + back + " on " + today;
					assertEquals(what, expected.first, view.getFirst());
					assertEquals(what, expected.last, view.getLast());
					assertEquals(what, expected.gains, view.getGains());
					assertEquals(what, expected.earlier, view.isEarlier());
					checks++;
					if (!expected.earlier || back == deepest)
					{
						break;
					}
				}
			}
		}
	}

	/** Paints the panel of the first player in each period, and checks its days, total, summary and skill gains. */
	private void paintAndCheck(LocalDate today) throws Exception
	{
		Player player = players.get(0);
		TrackerPanel panel = new TrackerPanel(store, tracker, Runnable::run, scheduler.clock(), GREY_SQUARES, config);
		panel.players(Collections.singletonMap(player.name, HiscoreEndpoint.NORMAL));
		settle();
		File dir = new File("build/periods");
		assertTrue(dir.isDirectory() || dir.mkdirs());
		for (PlayerView.Span period : PlayerView.Span.values())
		{
			click(panel, period.name().charAt(0) + period.name().substring(1).toLowerCase(Locale.ROOT));
			ImageIO.write(paint(panel), "png", new File(dir, today + "-" + period.name().toLowerCase(Locale.ROOT) + ".png"));

			Expected expected = player.expected(period, 0, today);
			String what = period + " on " + today;
			assertEquals(what, days(expected), range(panel));
			List<String> texts = texts(panel);
			Long overall = expected.gains.get(HiscoreSkill.OVERALL);
			String total = overall == null ? "No XP gained" : "+" + TrackerPanel.brief(overall) + " XP";
			int from = texts.indexOf(total);
			int to = texts.indexOf("▾ Skills");
			assertTrue(what + " shows " + total + " in " + texts, from >= 0 && from < to);
			long rows = texts.subList(from + 1, to).stream().filter(text -> text.startsWith("+")).count();
			assertEquals(what + ": a row for every change, in " + texts, expected.gains.size() - (overall == null ? 0 : 1), rows);
			long skillGains = texts.subList(to, texts.size()).stream().filter(text -> text.startsWith("+") && text.endsWith(" xp")).count();
			assertEquals(what, expected.gains.keySet().stream().filter(skill -> skill.getType() == HiscoreSkillType.SKILL).count(), skillGains);
		}
	}

	/** The days as the panel writes them. */
	private static String days(Expected expected)
	{
		if (expected.first.equals(expected.last))
		{
			return "Today";
		}
		if (expected.first.getYear() != expected.last.getYear())
		{
			return DAY_OF_YEAR.format(expected.first) + " – " + DAY_OF_YEAR.format(expected.last);
		}
		return (expected.first.getMonth() == expected.last.getMonth() ? String.valueOf(expected.first.getDayOfMonth()) : DAY.format(expected.first))
			+ " – " + DAY.format(expected.last);
	}

	/** A new start of the client: a new store and tracker on the same folder and settings. */
	private void restart()
	{
		if (tracker != null)
		{
			tracker.stop();
			scheduler.runAll();
		}
		store = new SnapshotStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), new Gson(), scheduler.clock());
		tracker = new Tracker(hiscores.client(), store, scheduler, scheduler.clock(), settings);
		scheduler.runAll();
	}

	/** Moves the clock of the scheduler, which the tracker and the store read, to a time of the day. */
	private void at(LocalDate date, LocalTime time)
	{
		long millis = Duration.between(SCHEDULER_START, date.atTime(time).toInstant(ZoneOffset.UTC)).toMillis();
		assertTrue("time only moves forward", millis >= scheduler.now);
		scheduler.now = millis;
	}

	/** The first day of a week, a month or a year. */
	private static boolean isEdge(LocalDate date)
	{
		return date.getDayOfWeek() == DayOfWeek.MONDAY || date.getDayOfMonth() == 1;
	}

	private static final class Expected
	{
		private LocalDate first;
		private LocalDate last;
		private boolean earlier;
		private Map<HiscoreSkill, Long> gains;
	}

	private static final class Lookup
	{
		private final LocalDate day;
		private final Map<HiscoreSkill, Long> numbers;

		private Lookup(LocalDate day, Map<HiscoreSkill, Long> numbers)
		{
			this.day = day;
			this.numbers = numbers;
		}
	}

	/**
	 * A player on the hiscores, and the oracle of its gains. It keeps every lookup, and the start
	 * that the store must keep: the first lookup, which moves only when rows older than a year fold.
	 */
	private final class Player
	{
		private final String name;
		private final int startDay;
		private final Map<HiscoreSkill, Long> numbers = new EnumMap<>(HiscoreSkill.class);
		private final List<Lookup> lookups = new ArrayList<>();
		private final TreeSet<LocalDate> rowDays = new TreeSet<>();
		private LocalDate since;
		private Map<HiscoreSkill, Long> start;

		private Player(String name, int startDay)
		{
			this.name = name;
			this.startDay = startDay;
			for (HiscoreSkill skill : SKILLS)
			{
				numbers.put(skill, 1_000_000L + random.nextInt(5_000_000));
			}
			for (HiscoreSkill score : SCORES)
			{
				numbers.put(score, 10L + random.nextInt(500));
			}
		}

		private String key()
		{
			return name.toLowerCase(Locale.ROOT);
		}

		/** The answer of the hiscores now. The player played since the last one, or not. */
		private String lookup()
		{
			if (!lookups.isEmpty() && random.nextInt(10) < 7)
			{
				for (HiscoreSkill skill : SKILLS)
				{
					numbers.merge(skill, random.nextInt(3) == 0 ? 0L : random.nextInt(80_000), Long::sum);
				}
				for (HiscoreSkill score : SCORES)
				{
					numbers.merge(score, random.nextInt(4) == 0 ? (long) random.nextInt(5) : 0L, Long::sum);
				}
			}
			Map<HiscoreSkill, Long> now = new EnumMap<>(numbers);
			now.put(HiscoreSkill.OVERALL, Arrays.stream(SKILLS).mapToLong(numbers::get).sum());
			LocalDate day = LocalDate.now(scheduler.clock());
			boolean changed = lookups.isEmpty() || !lookups.get(lookups.size() - 1).numbers.equals(now);
			lookups.add(new Lookup(day, now));
			if (changed)
			{
				written(day, now);
			}
			return json(now);
		}

		/** What the store does with a lookup that changed a number: a row of the day, and the fold of rows older than a year. */
		private void written(LocalDate day, Map<HiscoreSkill, Long> now)
		{
			if (since == null)
			{
				since = day;
				start = now;
			}
			rowDays.add(day);
			TreeSet<LocalDate> old = new TreeSet<>(rowDays.headSet(day.minusYears(1), false));
			if (old.size() > 1)
			{
				rowDays.removeAll(old);
				rowDays.add(old.last());
				if (old.last().isAfter(since))
				{
					since = old.last();
					start = at(since);
				}
			}
		}

		/** The numbers of the last lookup on or before the day. */
		private Map<HiscoreSkill, Long> at(LocalDate day)
		{
			Map<HiscoreSkill, Long> found = null;
			for (Lookup lookup : lookups)
			{
				if (!lookup.day.isAfter(day))
				{
					found = lookup.numbers;
				}
			}
			return found;
		}

		private Expected expected(PlayerView.Span period, int back, LocalDate today)
		{
			LocalDate from;
			LocalDate to;
			switch (period)
			{
				case DAY:
					from = today.minusDays(back);
					to = from;
					break;
				case WEEK:
					from = today.minusDays(today.getDayOfWeek().getValue() - 1).minusWeeks(back);
					to = from.plusDays(6);
					break;
				case MONTH:
					from = today.withDayOfMonth(1).minusMonths(back);
					to = from.plusMonths(1).minusDays(1);
					break;
				default:
					from = LocalDate.of(today.getYear() - back, 1, 1);
					to = LocalDate.of(today.getYear() - back, 12, 31);
			}
			Expected expected = new Expected();
			expected.first = since.isAfter(from) ? since : from;
			expected.last = to.isAfter(today) ? today : to;
			expected.earlier = since.isBefore(from);
			Map<HiscoreSkill, Long> base = expected.first.equals(since) ? start : at(expected.first.minusDays(1));
			Map<HiscoreSkill, Long> end = back == 0 ? lookups.get(lookups.size() - 1).numbers : at(expected.last);
			expected.gains = new EnumMap<>(HiscoreSkill.class);
			end.forEach((skill, value) ->
			{
				long gain = value - base.get(skill);
				if (gain != 0)
				{
					expected.gains.put(skill, gain);
				}
			});
			return expected;
		}

		private String json(Map<HiscoreSkill, Long> now)
		{
			JsonArray skills = new JsonArray();
			JsonArray activities = new JsonArray();
			int total = 0;
			for (HiscoreSkill skill : SKILLS)
			{
				int level = Math.min(Experience.MAX_REAL_LEVEL, Experience.getLevelForXp(now.get(skill).intValue()));
				total += level;
				skills.add(entry(skill, level, now.get(skill)));
			}
			skills.add(entry(HiscoreSkill.OVERALL, total, now.get(HiscoreSkill.OVERALL)));
			for (HiscoreSkill score : SCORES)
			{
				JsonObject entry = new JsonObject();
				entry.addProperty("name", score.getName());
				entry.addProperty("rank", 1000);
				entry.addProperty("score", now.get(score));
				activities.add(entry);
			}
			JsonObject answer = new JsonObject();
			answer.addProperty("name", name);
			answer.add("skills", skills);
			answer.add("activities", activities);
			return answer.toString();
		}

		private JsonObject entry(HiscoreSkill skill, int level, long xp)
		{
			JsonObject entry = new JsonObject();
			entry.addProperty("name", skill.getName());
			entry.addProperty("rank", 1000);
			entry.addProperty("level", level);
			entry.addProperty("xp", xp);
			return entry;
		}
	}
}
