package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.util.Filepath;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Plays more than a year of lookups for many players through the real tracker and store, in time
 * zones from UTC-11 to UTC+14, with and without summer time, and checks every period against an
 * oracle that keeps every lookup and dates it by the clock of the player's computer.
 *
 * <p>Lookups come at random times of the day: after midnight, in the hours that summer time skips
 * or repeats, in the morning, in the evening, and a few minutes before midnight, so that a pass
 * of the roster can cross midnight between two players. Players join on different days, one is
 * not on the hiscores, one changes its account type, and the client restarts every three weeks.
 * A second test starts on the UTC days of the earlier versions and updates part way through.</p>
 */
public class ZonedSimulationTest
{
	private static final Instant SCHEDULER_START = Instant.parse("2026-12-12T10:00:00Z");
	private static final LocalDate FIRST_DAY = LocalDate.parse("2026-12-13");
	private static final int DAYS = 400;
	private static final int RESTART_EVERY = 21;
	private static final int SWEEP_EVERY = 100;
	private static final List<String> ZONES = Arrays.asList("UTC", "America/New_York", "Australia/Sydney",
		"Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kathmandu", "Europe/London", "America/St_Johns",
		// Summer time begins or ends at midnight.
		"America/Santiago", "America/Havana");
	private static final HiscoreSkill[] SKILLS = {HiscoreSkill.ATTACK, HiscoreSkill.SLAYER, HiscoreSkill.FARMING, HiscoreSkill.RUNECRAFT};
	private static final HiscoreSkill[] SCORES = {HiscoreSkill.ZULRAH, HiscoreSkill.VORKATH, HiscoreSkill.CLUE_SCROLL_ALL, HiscoreSkill.TEMPOROSS};
	private static final String GHOST = "Pimp Ghost";

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void everyPeriodMatchesTheOracleInEveryTimeZone() throws Exception
	{
		int checks = 0;
		long seed = 20261215;
		for (String zone : ZONES)
		{
			World world = new World(ZoneId.of(zone), seed++);
			checks += world.playEveryDay();
		}
		assertTrue("checked " + checks, checks > 50_000);
		System.out.println("ZonedSimulationTest checked " + checks + " periods");
	}

	@Test
	public void anUpdateFromUtcDaysMatchesTheOracleOnEveryDayAfter() throws Exception
	{
		long seed = 4242;
		for (String zone : Arrays.asList("America/New_York", "Australia/Sydney", "Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kathmandu", "America/Santiago"))
		{
			for (int hour : new int[]{1, 9, 15, 20, 23})
			{
				new World(ZoneId.of(zone), seed++).update(hour);
			}
		}
	}

	@Test
	public void aComputerThatChangesTimeZoneLosesNothing() throws Exception
	{
		new World(ZoneId.of("America/Los_Angeles"), 77).travel(ZoneId.of("Pacific/Auckland"));
		new World(ZoneId.of("Pacific/Auckland"), 78).travel(ZoneId.of("America/Los_Angeles"));
	}

	private final class World
	{
		private final ZoneId zone;
		private final Random random;
		private final ManualScheduler scheduler = new ManualScheduler();
		private final Hiscores hiscores = new Hiscores(scheduler);
		private final Settings settings = new Settings();
		private final List<Player> players = new ArrayList<>();
		private final File dir;
		private Clock clock;
		private SnapshotStore store;
		private Tracker tracker;
		private int checks;
		private final Map<String, Map<LocalDate, Map<HiscoreSkill, Long>>> seen = new HashMap<>();

		private World(ZoneId zone, long seed) throws IOException
		{
			this.zone = zone;
			this.random = new Random(seed);
			this.dir = folder.newFolder();
			String[] names = {"Ash", "nite Birch", "CEDAR", "Dog wood", "Elm_Tree", "Fir", "Gum Iron", "Hazel", "Iron Ivy", "Juniper", "Kapok", "Larch"};
			int[] starts = {0, 0, 1, 3, 9, 30, 45, 90, 120, 200, 300, 380};
			for (int i = 0; i < names.length; i++)
			{
				Player player = new Player(names[i], starts[i], i % 4 == 1 ? HiscoreEndpoint.IRONMAN : HiscoreEndpoint.NORMAL);
				players.add(player);
				hiscores.made.put(player.name.toLowerCase(Locale.ROOT), player::lookup);
			}
		}

		/** Every day of the simulation in the zone of the world. */
		private int playEveryDay() throws IOException
		{
			clock = new MovableClock(() -> SCHEDULER_START.plusMillis(scheduler.now), zone);
			restart();
			for (int day = 0; day < DAYS; day++)
			{
				LocalDate date = FIRST_DAY.plusDays(day);
				if (day > 0 && day % RESTART_EVERY == 0)
				{
					restart();
				}
				play(day, date);
				if (day == 150)
				{
					// During the day, after its lookups.
					changeType();
				}
				LocalDate today = LocalDate.now(clock);
				boolean sweep = day == DAYS - 1 || day % SWEEP_EVERY == SWEEP_EVERY - 1;
				check(today, sweep ? Integer.MAX_VALUE : isEdge(today) || isEdge(today.plusDays(1)) ? 1 : 0);
				stable(today, date);
			}
			assertTrue(zone + ": the fold of rows older than a year was played", players.get(0).since.isAfter(FIRST_DAY));
			checkRequests();
			return checks;
		}

		/**
		 * Thirty days on the UTC days of the earlier versions, then the update at the given hour of the
		 * player's day, then thirty days on the days of the player's zone.
		 */
		private void update(int hour) throws IOException
		{
			clock = new MovableClock(() -> SCHEDULER_START.plusMillis(scheduler.now), ZoneOffset.UTC);
			restart();
			int switchDay = 30;
			for (int day = 0; day < switchDay; day++)
			{
				play(day, FIRST_DAY.plusDays(day));
			}
			// The old version looks up once more an hour before the update, which in the evening west of UTC is tomorrow in UTC.
			session(FIRST_DAY.plusDays(switchDay), LocalTime.of(hour - 1, 0), true, switchDay);
			// The update: the client starts again with days of the player's zone, at the hour given.
			at(FIRST_DAY.plusDays(switchDay), LocalTime.of(hour, 30));
			clock = new MovableClock(() -> SCHEDULER_START.plusMillis(scheduler.now), zone);
			restart();
			LocalDate updated = LocalDate.now(clock);
			// What the update means: a row or a start of tomorrow, in UTC, is on today. The rest keep their UTC days.
			for (Player player : players)
			{
				for (Lookup lookup : player.lookups)
				{
					if (lookup.day.isAfter(updated))
					{
						lookup.day = updated;
					}
				}
				if (player.since != null && player.since.isAfter(updated))
				{
					player.since = updated;
				}
			}
			for (int day = switchDay; day < switchDay + 30; day++)
			{
				LocalDate date = FIRST_DAY.plusDays(day);
				if (day > switchDay)
				{
					play(day, date);
				}
				else
				{
					// No more XP that evening, so only a file read rewrites the rows of tomorrow.
					tracker.start(players.get(0).name, players.get(0).type);
					scheduler.runAll();
				}
				LocalDate today = LocalDate.now(clock);
				check(today, day == switchDay + 29 ? Integer.MAX_VALUE : 1);
				stable(today, date);
			}
		}

		/**
		 * Days in one zone, then in a zone a day ahead, then back: a laptop that travels, and the
		 * client started again in each. Nothing is lost, no gain is negative, and no file is skipped.
		 */
		private void travel(ZoneId there) throws IOException
		{
			ZoneId home = zone;
			int day = 0;
			for (ZoneId leg : new ZoneId[]{home, there, home})
			{
				clock = new MovableClock(() -> SCHEDULER_START.plusMillis(scheduler.now), leg);
				restart();
				for (int end = day + 15; day < end; day++)
				{
					play(day, FIRST_DAY.plusDays(day));
					LocalDate today = LocalDate.now(clock);
					for (Player player : players)
					{
						if (player.since == null)
						{
							continue;
						}
						Snapshot latest = store.latest(player.name);
						player.last().forEach((skill, value) ->
							assertEquals(leg + " " + player.name + " " + skill, value.longValue(), Snapshot.value(skill, latest.get(skill))));
						for (PlayerView.Span period : PlayerView.Span.values())
						{
							PlayerView view = PlayerView.of(store, player.name, player.type, period, 0, today);
							assertTrue(leg + " " + player.name + " " + period, !view.getFirst().isAfter(view.getLast()));
							view.getGains().forEach((skill, gain) -> assertTrue(leg + " " + player.name + " " + skill + " " + gain, gain > 0));
						}
					}
				}
			}
		}

		/**
		 * A day that is over never changes: its Day view, as it stood at the end of the day, is the
		 * same on each of the next three days.
		 */
		private void stable(LocalDate today, LocalDate date) throws IOException
		{
			for (Player player : players)
			{
				if (player.since == null)
				{
					continue;
				}
				Map<LocalDate, Map<HiscoreSkill, Long>> days = seen.computeIfAbsent(player.name.toLowerCase(Locale.ROOT), key -> new HashMap<>());
				for (Map.Entry<LocalDate, Map<HiscoreSkill, Long>> day : days.entrySet())
				{
					long back = java.time.temporal.ChronoUnit.DAYS.between(day.getKey(), today);
					if (back >= 1 && back <= 3)
					{
						PlayerView view = PlayerView.of(store, player.name, player.type, PlayerView.Span.DAY, (int) back, today);
						assertEquals(zone + ": " + player.name + " Day " + day.getKey() + " seen again on " + today, day.getValue(), view.getGains());
					}
				}
				// Only when no lookup of this day is still to come: the pass did not cross midnight.
				if (today.equals(date))
				{
					days.put(today, PlayerView.of(store, player.name, player.type, PlayerView.Span.DAY, 0, today).getGains());
				}
			}
		}

		/** The lookups of one day, at times of the day in the zone of the world. */
		private void play(int day, LocalDate date)
		{
			boolean newPlayer = players.stream().anyMatch(player -> player.startDay == day);
			boolean edge = isEdge(date) || isEdge(date.plusDays(1));
			boolean login = true;
			if (random.nextInt(4) == 0 || isEdge(date))
			{
				// After midnight, and in the hours that summer time skips or repeats.
				session(date, LocalTime.of(random.nextInt(3), 1 + random.nextInt(59)), login, day);
				login = false;
			}
			if (day == 0 || newPlayer || random.nextInt(10) < 8)
			{
				session(date, LocalTime.of(8 + random.nextInt(6), random.nextInt(60)), login, day);
				login = false;
			}
			if (random.nextInt(10) < 3)
			{
				session(date, LocalTime.of(16 + random.nextInt(4), random.nextInt(60)), login, day);
				login = false;
			}
			if (edge || random.nextInt(10) < 3)
			{
				// A pass a few seconds before midnight crosses it between two players.
				session(date, LocalTime.of(23, 59, 40 + random.nextInt(15)), login, day);
			}
			if (day == 0)
			{
				// A name that is not on the hiscores, as a player who changed name.
				tracker.add(GHOST, HiscoreEndpoint.NORMAL);
				scheduler.runAll();
			}
		}

		private void session(LocalDate date, LocalTime time, boolean login, int day)
		{
			at(date, time);
			if (login)
			{
				tracker.start(players.get(0).name, players.get(0).type);
			}
			else
			{
				tracker.refreshAll();
			}
			for (Player player : players)
			{
				if (player.startDay == day && day > 0 && !player.added)
				{
					tracker.add(player.name, player.type);
				}
				if (player.startDay == 0 && day == 0 && !player.added && player != players.get(0))
				{
					tracker.add(player.name, player.type);
				}
				if (player.startDay <= day)
				{
					player.added = true;
				}
			}
			scheduler.runAll();
		}

		/** A player is added again with another account type: its history goes on. */
		private void changeType()
		{
			Player player = players.get(2);
			player.type = HiscoreEndpoint.HARDCORE_IRONMAN;
			tracker.add(player.name.toLowerCase(Locale.ROOT), player.type);
			scheduler.runAll();
			assertEquals(HiscoreEndpoint.HARDCORE_IRONMAN.name(), settings.get(Tracker.ROSTER_KEY + player.name.toLowerCase(Locale.ROOT)));
			assertEquals(null, settings.get(Tracker.ROSTER_KEY + player.name));
			player.name = player.name.toLowerCase(Locale.ROOT);
		}

		/** Each player was looked up on the hiscores of its account type, and the name not on them too. */
		private void checkRequests()
		{
			for (int i = 0; i < hiscores.requests.size(); i++)
			{
				String name = hiscores.requests.get(i);
				if (name.equals(GHOST.toLowerCase(Locale.ROOT)))
				{
					continue;
				}
				Player player = players.stream().filter(p -> p.name.equalsIgnoreCase(name)).findFirst().orElseThrow();
				HiscoreEndpoint expected = player == players.get(2) && player.typeChangedAt != null && i >= player.typeChangedAt
					? HiscoreEndpoint.HARDCORE_IRONMAN : player.firstType;
				assertEquals(name + " request " + i, expected, hiscores.endpoints.get(i));
			}
			assertTrue(hiscores.requests.contains(GHOST.toLowerCase(Locale.ROOT)));
		}

		/** The periods of every player, back as far as asked. */
		private void check(LocalDate today, int deepest) throws IOException
		{
			for (Player player : players)
			{
				if (player.since == null)
				{
					continue;
				}
				for (PlayerView.Span period : PlayerView.Span.values())
				{
					for (int back = 0; ; back++)
					{
						Expected expected = player.expected(period, back, today);
						PlayerView view = PlayerView.of(store, player.name, player.type, period, back, today);
						String what = zone + ": " + player.name + " " + period + " back " + back + " on " + today;
						assertEquals(what, expected.first, view.getFirst());
						assertEquals(what, expected.last, view.getLast());
						assertEquals(what, expected.gains, view.getGains());
						assertEquals(what, expected.earlier, view.isEarlier());
						checks++;
						if (!expected.earlier || back >= deepest)
						{
							break;
						}
					}
				}
			}
			// The name not on the hiscores has no history and no gains, and breaks no other player.
			PlayerView ghost = PlayerView.of(store, GHOST, HiscoreEndpoint.NORMAL, PlayerView.Span.DAY, 0, today);
			assertTrue(ghost.getGains().isEmpty());
			assertTrue(ghost.getLatest().isEmpty());
			assertEquals(today, ghost.getFirst());
		}

		private void restart()
		{
			if (tracker != null)
			{
				tracker.stop();
				scheduler.runAll();
			}
			store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), new Gson(), clock);
			tracker = new Tracker(hiscores.client(), store, scheduler, clock, settings);
			scheduler.runAll();
		}

		/** Moves the time to a time of the day in the zone of the world, or leaves it when it is already later. */
		private void at(LocalDate date, LocalTime time)
		{
			long millis = Duration.between(SCHEDULER_START, date.atTime(time).atZone(zone).toInstant()).toMillis();
			scheduler.now = Math.max(scheduler.now, millis);
		}

		private final class Player
		{
			private String name;
			private final int startDay;
			private final HiscoreEndpoint firstType;
			private HiscoreEndpoint type;
			private Integer typeChangedAt;
			private boolean added;
			private final Map<HiscoreSkill, Long> numbers = new EnumMap<>(HiscoreSkill.class);
			private final List<Lookup> lookups = new ArrayList<>();
			private final TreeSet<LocalDate> rowDays = new TreeSet<>();
			private LocalDate since;
			private Map<HiscoreSkill, Long> start;

			private Player(String name, int startDay, HiscoreEndpoint type)
			{
				this.name = name;
				this.startDay = startDay;
				this.firstType = type;
				this.type = type;
				for (HiscoreSkill skill : SKILLS)
				{
					numbers.put(skill, 100_000L + random.nextInt(5_000_000));
				}
				for (HiscoreSkill score : SCORES)
				{
					numbers.put(score, 10L + random.nextInt(500));
				}
			}

			/** The answer of the hiscores now. The player played since the last one, or not. */
			private String lookup()
			{
				if (type == HiscoreEndpoint.HARDCORE_IRONMAN && typeChangedAt == null)
				{
					typeChangedAt = hiscores.requests.size() - 1;
				}
				if (!lookups.isEmpty() && random.nextInt(10) < 6)
				{
					for (HiscoreSkill skill : SKILLS)
					{
						numbers.merge(skill, random.nextInt(3) == 0 ? 0L : random.nextInt(120_000), Long::sum);
					}
					for (HiscoreSkill score : SCORES)
					{
						numbers.merge(score, random.nextInt(4) == 0 ? (long) random.nextInt(5) : 0L, Long::sum);
					}
				}
				Map<HiscoreSkill, Long> now = new EnumMap<>(numbers);
				now.put(HiscoreSkill.OVERALL, Arrays.stream(SKILLS).mapToLong(numbers::get).sum());
				LocalDate day = LocalDate.now(clock);
				boolean changed = lookups.isEmpty() || !last().equals(now);
				lookups.add(new Lookup(day, now));
				if (changed)
				{
					written(day, now);
				}
				return json(now);
			}

			private Map<HiscoreSkill, Long> last()
			{
				return lookups.get(lookups.size() - 1).numbers;
			}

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
				Map<HiscoreSkill, Long> end = back == 0 ? last() : at(expected.last);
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
					entry.addProperty("rank", 1000 + random.nextInt(50));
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
				// Ranks move on their own, which writes nothing.
				entry.addProperty("rank", 1000 + random.nextInt(50));
				entry.addProperty("level", level);
				entry.addProperty("xp", xp);
				return entry;
			}
		}
	}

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
		private LocalDate day;
		private final Map<HiscoreSkill, Long> numbers;

		private Lookup(LocalDate day, Map<HiscoreSkill, Long> numbers)
		{
			this.day = day;
			this.numbers = numbers;
		}
	}
}
