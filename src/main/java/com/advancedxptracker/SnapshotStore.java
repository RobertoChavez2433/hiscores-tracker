package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.Filepath;

/**
 * The history of each tracked player, one small file per player.
 *
 * <p>A row is kept for each day, in the time zone of the clock, on which a lookup showed a new XP or score, and it holds only
 * the XP or score of the entries that changed since the row before. Ranks are kept once, as they
 * stood at the last write, because only the newest rank is shown. A change of rank alone writes
 * nothing: the newest ranks are kept in memory until the next real change. Levels of skills are
 * not stored, because they follow from the XP.</p>
 *
 * <p>The file also keeps the start of the player: the day and the full numbers of the first
 * lookup ever recorded. A row of a day holds the numbers of the last lookup of that day, so without
 * the start the gain of the first day would be lost. The start is written once and only moves
 * when rows older than a year are folded, so that no period reaches back past the history kept.</p>
 *
 * <p>Only the newest numbers of each player stay in memory, so that a long roster costs little heap.
 * The rows are read from the file when a change is written. A write goes to a temporary file that
 * then replaces the old one. Files are read and written through {@link Filepath}, in the folder of
 * the plugin. Callers keep reads and writes off the client thread.</p>
 */
@Slf4j
final class SnapshotStore
{
	private static final Pattern FILE_NAME = Pattern.compile("[a-z0-9_-]{1,12}");

	private final Filepath dir;
	private final Gson gson;
	private final Clock clock;
	/** The newest numbers of each player asked for so far, which can hold newer ranks than the file. */
	private final Map<String, Snapshot> newest = new HashMap<>();

	SnapshotStore(Filepath dir, Gson gson, Clock clock)
	{
		this.dir = dir;
		this.gson = gson;
		this.clock = clock;
	}

	/**
	 * Keeps the snapshot as the newest numbers of the player. When an XP or a score changed, the
	 * row of today is written, replacing a row of today that is already there.
	 *
	 * @return whether an XP or a score changed, so that the file was written
	 */
	synchronized boolean record(String player, Snapshot snapshot) throws IOException
	{
		String key = fileName(player);
		Snapshot last = newest(key);
		Snapshot merged = last.updatedBy(snapshot);
		if (merged.changesFrom(last).isEmpty())
		{
			newest.put(key, merged);
			return false;
		}

		History history = read(key);
		LocalDate today = LocalDate.now(clock);
		if (history.startDay == null)
		{
			history.startDay = today;
			history.start = merged.withRanks(Collections.emptyMap());
		}
		if (history.rows.tailMap(today, false).isEmpty())
		{
			Snapshot before = fold(history.rows.headMap(today, false));
			history.rows.put(today, merged.changesFrom(before));
			dropOlderThanOneYear(history, today);
		}
		else
		{
			// Days after today: the clock is behind them, or ran ahead once. No day is written into
			// the past, which would change the baseline of every day after it: the changes join the
			// newest row, which comes before nothing, until today is that day again.
			log.warn("The history of {} has days after today: the clock of this computer is or was wrong", key);
			LocalDate newestDay = history.rows.lastKey();
			history.rows.put(newestDay, history.rows.get(newestDay).updatedBy(merged.changesFrom(fold(history.rows))));
		}
		write(key, history, merged);
		// Set after the write, so that a failed write is tried again by the next lookup.
		newest.put(key, merged);
		return true;
	}

	@Nullable
	synchronized Snapshot latest(String player) throws IOException
	{
		Snapshot latest = newest(fileName(player));
		return latest.isEmpty() ? null : latest;
	}

	/**
	 * The numbers of the player as they stood at the start of a day: the start on the start
	 * day, else the fold of every row before that day. A row of that day itself holds numbers from
	 * later in the day, so it is never the baseline. The gain of a period is
	 * {@code latest(player).minus(asOf(player, first))}.
	 *
	 * @return null when the player has no history, or the day is before its start
	 */
	@Nullable
	synchronized Snapshot asOf(String player, LocalDate day) throws IOException
	{
		History history = read(fileName(player));
		if (history.startDay == null || day.isBefore(history.startDay))
		{
			return null;
		}
		return day.equals(history.startDay) ? history.start : fold(history.rows.headMap(day, false));
	}

	/** The day of the start of the player, from which every period counts, or null when it has no history. */
	@Nullable
	synchronized LocalDate since(String player) throws IOException
	{
		return read(fileName(player)).startDay;
	}

	/**
	 * The file of a player as read: the start, the changes of each day, with no ranks, and the fold
	 * of them with the ranks.
	 */
	private static final class History
	{
		@Nullable
		private LocalDate startDay;
		private Snapshot start = Snapshot.EMPTY;
		private final TreeMap<LocalDate, Snapshot> rows = new TreeMap<>();
		private Snapshot latest = Snapshot.EMPTY;
		/** A row or the start was dated tomorrow, and is read as of today. */
		private boolean moved;
	}

	/**
	 * The file of a player: the start, the rank of each entry at the last write, and the changes of
	 * each day. A file written before the start was kept has none, and its first row is its start.
	 */
	private static final class Stored
	{
		private StoredStart start;
		private Map<String, Integer> ranks;
		private Map<String, Map<String, JsonElement>> days;
	}

	private static final class StoredStart
	{
		private String day;
		private Map<String, JsonElement> numbers;
	}

	/** Deletes the file of the player, and anything moved aside for it. */
	synchronized void forget(String player) throws IOException
	{
		String key = fileName(player);
		newest.remove(key);
		file(key).deleteIfExists();
		aside(file(key)).deleteIfExists();
	}

	/**
	 * Rows from before one year ago fold into one row, on the last of their days. It holds the
	 * numbers as they stood when the year began, so the gain of a full year can still be read. The
	 * folded row becomes the start, because the history before it is gone.
	 */
	private static void dropOlderThanOneYear(History history, LocalDate today)
	{
		NavigableMap<LocalDate, Snapshot> old = history.rows.headMap(today.minusYears(1), false);
		// A gap of more than a year after the old rows may be a clock that jumped ahead, so they
		// stay as they are. A player back after a year only keeps a few more rows.
		LocalDate after = old.isEmpty() ? null : history.rows.higherKey(old.lastKey());
		if (after != null && after.isAfter(old.lastKey().plusYears(1)))
		{
			return;
		}
		if (old.size() > 1)
		{
			LocalDate last = old.lastKey();
			Snapshot folded = fold(old);
			old.clear();
			history.rows.put(last, folded);
			if (last.isAfter(history.startDay))
			{
				history.startDay = last;
				history.start = folded;
			}
		}
	}

	private static Snapshot fold(Map<LocalDate, Snapshot> rows)
	{
		Snapshot folded = Snapshot.EMPTY;
		for (Snapshot changes : rows.values())
		{
			folded = folded.updatedBy(changes);
		}
		return folded;
	}

	private Snapshot newest(String key) throws IOException
	{
		Snapshot latest = newest.get(key);
		if (latest == null)
		{
			latest = read(key).latest;
			newest.put(key, latest);
		}
		return latest;
	}

	/**
	 * The file of the player as read. A file with a row or a start of tomorrow is written again at
	 * once with them on today, so that they stay on the day they were looked up.
	 */
	private History read(String key) throws IOException
	{
		Filepath file = file(key);
		if (!file.exists())
		{
			return new History();
		}

		History history;
		try (Reader reader = file.openBufferedReader())
		{
			history = history(gson.fromJson(reader, Stored.class), LocalDate.now(clock));
		}
		// Not JSON, or JSON with a day or a number that cannot be read.
		catch (RuntimeException e)
		{
			Filepath aside = aside(file);
			log.warn("Unreadable history file {}, moved to {}", file, aside, e);
			file.moveTo(aside, StandardCopyOption.REPLACE_EXISTING);
			return new History();
		}
		if (history.moved)
		{
			try
			{
				write(key, history, history.latest);
			}
			catch (IOException e)
			{
				// The file is still read right; it is written again at the next read or change.
				log.warn("The history of {} could not be written with the days of this time zone", key, e);
			}
		}
		return history;
	}

	/**
	 * A row or a start dated tomorrow comes from a clock in another time zone, such as the UTC days
	 * that earlier versions kept for a player west of UTC, and is read as of today. A day after
	 * tomorrow means that the clock is behind, or ran ahead once: such a row is kept on its day, and
	 * {@link #record} adds to it until that day comes.
	 *
	 * <p>A player east of UTC has the reverse: rows of the earlier versions dated yesterday in
	 * UTC can hold lookups of this morning. They stay on yesterday, because a row does not keep the
	 * time of its lookup. That shifts some hours of gains once, on the day of the update.</p>
	 */
	private static History history(@Nullable Stored stored, LocalDate today)
	{
		History history = new History();
		if (stored != null && stored.days != null)
		{
			// A day after tomorrow means the clock is behind: then tomorrow is a real day, and stays.
			boolean behind = stored.days.keySet().stream().anyMatch(day -> LocalDate.parse(day).isAfter(today.plusDays(1)));
			LocalDate moveTo = behind ? null : today;
			stored.days.forEach((day, row) ->
			{
				LocalDate date = LocalDate.parse(day);
				history.rows.merge(on(history, date, moveTo), fromRow(row), Snapshot::updatedBy);
			});
			Map<HiscoreSkill, Integer> ranks = new EnumMap<>(HiscoreSkill.class);
			if (stored.ranks != null)
			{
				stored.ranks.forEach((name, rank) ->
				{
					HiscoreSkill skill = known(name);
					if (skill != null)
					{
						ranks.put(skill, rank);
					}
				});
			}
			history.latest = fold(history.rows).withRanks(ranks);
			if (stored.start != null && stored.start.day != null && stored.start.numbers != null)
			{
				history.startDay = LocalDate.parse(stored.start.day);
				history.start = fromRow(stored.start.numbers);
			}
			else if (!history.rows.isEmpty())
			{
				history.startDay = history.rows.firstKey();
				history.start = history.rows.firstEntry().getValue();
			}
			if (history.startDay != null)
			{
				history.startDay = on(history, history.startDay, moveTo);
			}
		}
		return history;
	}

	/** The day as read: tomorrow is today, unless today is null, and every other day is kept. */
	private static LocalDate on(History history, LocalDate date, @Nullable LocalDate today)
	{
		if (today != null && date.equals(today.plusDays(1)))
		{
			history.moved = true;
			return today;
		}
		return date;
	}

	private void write(String key, History history, Snapshot latest) throws IOException
	{
		Stored stored = new Stored();
		stored.start = new StoredStart();
		stored.start.day = history.startDay.toString();
		stored.start.numbers = toRow(history.start);
		stored.ranks = new LinkedHashMap<>();
		latest.entries().forEach((skill, entry) ->
		{
			if (entry.getRank() > 0)
			{
				stored.ranks.put(skill.name(), entry.getRank());
			}
		});
		stored.days = new LinkedHashMap<>();
		history.rows.forEach((day, changes) -> stored.days.put(day.toString(), toRow(changes)));

		dir.createDirectories();
		Filepath target = file(key);
		Filepath temp = dir.createTempFile(target.getFileName(), ".tmp");
		try
		{
			try (Writer writer = temp.openBufferedWriter())
			{
				gson.toJson(stored, writer);
			}
			temp.moveTo(target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		finally
		{
			temp.deleteIfExists();
		}
	}

	/**
	 * A row maps the name of each {@link HiscoreSkill} to its XP or score. Only the overall entry
	 * is a pair of level and XP, because its level does not follow from the XP alone.
	 */
	private static Map<String, JsonElement> toRow(Snapshot changes)
	{
		Map<String, JsonElement> row = new LinkedHashMap<>();
		changes.entries().forEach((skill, entry) ->
		{
			long value = Snapshot.value(skill, entry);
			if (skill == HiscoreSkill.OVERALL)
			{
				JsonArray pair = new JsonArray();
				pair.add(entry.getLevel());
				pair.add(value);
				row.put(skill.name(), pair);
			}
			else
			{
				row.put(skill.name(), new JsonPrimitive(value));
			}
		});
		return row;
	}

	private static Snapshot fromRow(Map<String, JsonElement> row)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		row.forEach((name, value) ->
		{
			HiscoreSkill skill = known(name);
			if (skill == null || value.isJsonArray() != (skill == HiscoreSkill.OVERALL))
			{
				log.debug("Skipping {}, which RuneLite no longer knows", name);
				return;
			}
			if (value.isJsonArray())
			{
				JsonArray pair = value.getAsJsonArray();
				entries.put(skill, new Skill(-1, pair.get(0).getAsInt(), pair.get(1).getAsLong()));
			}
			else
			{
				entries.put(skill, entry(skill, value.getAsLong()));
			}
		});
		return new Snapshot(entries);
	}

	/** An entry with no rank, in the shape that RuneLite gives it: XP for a skill, and the score in the level for the rest. */
	private static Skill entry(HiscoreSkill skill, long value)
	{
		return skill.getType() == HiscoreSkillType.SKILL
			? new Skill(-1, Math.min(Experience.MAX_REAL_LEVEL, Experience.getLevelForXp((int) value)), value)
			: new Skill(-1, (int) value, -1);
	}

	@Nullable
	private static HiscoreSkill known(String name)
	{
		try
		{
			return HiscoreSkill.valueOf(name);
		}
		catch (IllegalArgumentException e)
		{
			return null;
		}
	}

	/**
	 * The file of a player. A name that Windows reserves, such as con or aux, is a valid player name
	 * that {@link Filepath} refuses, so its file gets an underscore. A trailing underscore is a
	 * trailing space in a name of the game, which no player has, so no two players share a file.
	 */
	private Filepath file(String key)
	{
		try
		{
			return dir.joinSegment(key + ".json");
		}
		catch (IllegalArgumentException e)
		{
			return dir.joinSegment(key + "_.json");
		}
	}

	/** Where an unreadable file of a player is moved, so that it is kept and not read again. */
	private Filepath aside(Filepath file)
	{
		return dir.joinSegment(file.getFileName() + ".bad");
	}

	/** Spaces and underscores are the same in a name of the game, and case does not count. */
	static String fileName(String player)
	{
		String key = player.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s\\u00a0_]+", "_");
		if (!FILE_NAME.matcher(key).matches())
		{
			throw new IllegalArgumentException("Not a player name: " + player);
		}
		return key;
	}
}
