package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.Filepath;

/**
 * Moves the history of the single data file of the old versions into the {@link SnapshotStore}, once.
 * The old file is read and renamed with {@code java.io}, as the old versions wrote it: it sits in the
 * RuneLite folder, outside the folder of the plugin, and is no new file. Delete this class in a
 * release on or after 2027-06-12.
 */
@Slf4j
final class OldDataFile
{
	static final String NAME = "hiscores-tracker-data.json";

	/** The old keys that are not the lower-case name of a {@link HiscoreSkill}. */
	private static final Map<String, HiscoreSkill> RENAMED = Map.ofEntries(
		Map.entry("barrows", HiscoreSkill.BARROWS_CHESTS),
		Map.entry("chambers_of_xeric_cm", HiscoreSkill.CHAMBERS_OF_XERIC_CHALLENGE_MODE),
		Map.entry("theatre_of_blood_hm", HiscoreSkill.THEATRE_OF_BLOOD_HARD_MODE),
		Map.entry("clue_all", HiscoreSkill.CLUE_SCROLL_ALL),
		Map.entry("clue_beginner", HiscoreSkill.CLUE_SCROLL_BEGINNER),
		Map.entry("clue_easy", HiscoreSkill.CLUE_SCROLL_EASY),
		Map.entry("clue_medium", HiscoreSkill.CLUE_SCROLL_MEDIUM),
		Map.entry("clue_hard", HiscoreSkill.CLUE_SCROLL_HARD),
		Map.entry("clue_elite", HiscoreSkill.CLUE_SCROLL_ELITE),
		Map.entry("clue_master", HiscoreSkill.CLUE_SCROLL_MASTER),
		Map.entry("lms", HiscoreSkill.LAST_MAN_STANDING),
		Map.entry("pvp_arena", HiscoreSkill.PVP_ARENA_RANK),
		Map.entry("soul_wars", HiscoreSkill.SOUL_WARS_ZEAL));

	private OldDataFile()
	{
	}

	/** One snapshot as the old versions stored it. */
	private static final class OldSnapshot
	{
		String username;
		long timestamp;
		String source;
		Map<String, OldEntry> skills;
		Map<String, OldEntry> activities;
	}

	private static final class OldEntry
	{
		int rank;
		int level;
		long xp;
		int score;
	}

	/**
	 * Moves the hiscores rows of each player into new files under the folder of the store, as one row
	 * for each day in the zone, then renames the old file so that this runs once. Rows that the old versions
	 * took from the game hold no bosses and no ranks, and are skipped. Each name is tracked in the
	 * case in which it was added: the old versions kept its account type under its lower-case name,
	 * or kept none for Normal. Run it before the tracker reads the roster, off the client thread.
	 */
	static void migrate(File oldFile, Filepath storeDir, Gson gson, Tracker.Settings settings, ZoneId zone) throws IOException
	{
		if (!oldFile.exists())
		{
			return;
		}

		Map<String, List<OldSnapshot>> players;
		try (Reader reader = Files.newBufferedReader(oldFile.toPath(), StandardCharsets.UTF_8))
		{
			players = gson.fromJson(reader, new TypeToken<Map<String, List<OldSnapshot>>>()
			{
			}.getType());
		}
		catch (JsonParseException e)
		{
			log.warn("The old data file {} is unreadable, and its history is not moved", oldFile, e);
			players = null;
		}

		if (players != null)
		{
			DayClock clock = new DayClock(zone);
			SnapshotStore store = new SnapshotStore(storeDir, gson, clock);
			for (List<OldSnapshot> snapshots : players.values())
			{
				if (snapshots == null || snapshots.isEmpty())
				{
					continue;
				}
				String name = snapshots.get(snapshots.size() - 1).username;
				try
				{
					move(name, snapshots, store, clock);
					track(name, settings);
				}
				catch (IllegalArgumentException e)
				{
					log.warn("Skipping {} from the old data file, which is not a player name", name);
				}
			}
		}

		Files.move(oldFile.toPath(), new File(oldFile.getPath() + ".migrated").toPath(), StandardCopyOption.REPLACE_EXISTING);
	}

	private static void track(String name, Tracker.Settings settings)
	{
		String oldKey = Tracker.ROSTER_KEY + name.toLowerCase(Locale.ROOT);
		String type = settings.get(oldKey);
		settings.unset(oldKey);
		settings.set(Tracker.ROSTER_KEY + name, type == null ? HiscoreEndpoint.NORMAL.name() : type);
	}

	/** Records the last hiscores row of each day in the zone of the clock, in order of day, as the store would have. */
	private static void move(String name, List<OldSnapshot> snapshots, SnapshotStore store, DayClock clock) throws IOException
	{
		if (store.latest(name) != null)
		{
			return;
		}

		TreeMap<LocalDate, OldSnapshot> lastOfDay = new TreeMap<>();
		for (OldSnapshot old : snapshots)
		{
			if ("client".equals(old.source) || old.activities == null || old.activities.isEmpty())
			{
				continue;
			}
			LocalDate day = Instant.ofEpochMilli(old.timestamp).atZone(clock.zone).toLocalDate();
			OldSnapshot kept = lastOfDay.get(day);
			if (kept == null || kept.timestamp <= old.timestamp)
			{
				lastOfDay.put(day, old);
			}
		}

		for (Map.Entry<LocalDate, OldSnapshot> row : lastOfDay.entrySet())
		{
			clock.day = row.getKey();
			store.record(name, snapshot(row.getValue()));
		}
	}

	private static Snapshot snapshot(OldSnapshot old)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		if (old.skills != null)
		{
			old.skills.forEach((key, entry) -> put(entries, key, new Skill(entry.rank, entry.level, entry.xp)));
		}
		old.activities.forEach((key, entry) -> put(entries, key, new Skill(entry.rank, entry.score, -1)));
		return new Snapshot(entries);
	}

	private static void put(Map<HiscoreSkill, Skill> entries, String key, Skill entry)
	{
		HiscoreSkill skill = RENAMED.get(key);
		if (skill == null)
		{
			try
			{
				skill = HiscoreSkill.valueOf(key.toUpperCase(Locale.ROOT));
			}
			catch (IllegalArgumentException e)
			{
				log.debug("Skipping {} from the old data file, which RuneLite does not know", key);
				return;
			}
		}
		entries.put(skill, entry);
	}

	/** Noon of the day that is being moved, in the zone of the player. */
	private static final class DayClock extends Clock
	{
		private final ZoneId zone;
		private LocalDate day = LocalDate.EPOCH;

		DayClock(ZoneId zone)
		{
			this.zone = zone;
		}

		@Override
		public ZoneId getZone()
		{
			return zone;
		}

		@Override
		public Clock withZone(ZoneId zone)
		{
			return this;
		}

		@Override
		public Instant instant()
		{
			return day.atTime(12, 0).atZone(zone).toInstant();
		}
	}
}
