package com.advancedxptracker;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreResult;
import net.runelite.client.util.Text;

/**
 * Looks up the players of the roster on the hiscores, one at a time, and records each answer in
 * the store.
 *
 * <p>A pass runs at login and when the user clicks Refresh. It has one request in flight, and the
 * next request starts a gap after the answer. A player asked for during a pass joins its end. A
 * failed lookup doubles the gap up to a limit, and its player goes to the back of the pass for one
 * more try. A player checked a moment ago is skipped, so a world hop, a new login or fast clicks on
 * Refresh cost no request.</p>
 *
 * <p>The roster is kept in the config keys {@code accounttype_<name>} of the old versions, each with
 * the name of a {@link HiscoreEndpoint}. A name is looked up on the hiscores of its account type.
 * The members of the group ironman join the roster as Normal, and a member who leaves the group is
 * removed, unless the user added that name before it was a member, or it is the logged-in player.</p>
 *
 * <p>The state of the tracker is kept on the scheduler, so the public methods only hand their work
 * to it and never block. A lookup runs on the scheduler with {@link HiscoreClient#lookup}, as the
 * chat commands of RuneLite do. {@link HiscoreClient#lookupAsync} is not used: its future never
 * completes when the hiscores answer with an error such as a 502.</p>
 */
@Slf4j
final class Tracker
{
	/**
	 * The wait between an answer and the next request. Measured on 2026-12-12: an answer takes about
	 * one second, and a gap of one second or of three seconds both gave a fast 502 for about one
	 * lookup in ten, scattered and never a 429. The 502s are a flaky gateway, not a limit.
	 */
	static final Duration GAP = Duration.ofSeconds(1);

	/** The longest gap. A lookup that fails at this gap stops the pass: the hiscores are down. */
	static final Duration LIMIT = Duration.ofSeconds(30);

	/** A player checked within this time is skipped. The hiscores change only when a player logs out. */
	static final Duration SKIP = Duration.ofMinutes(5);

	/** The prefix of the config key of each tracked name. Its value is the name of a {@link HiscoreEndpoint}. */
	static final String ROSTER_KEY = "accounttype_";

	/** The config key that holds the players that the group added to the roster, as a list of player keys. */
	static final String GROUP_KEY = "groupmembers";

	/** The config key that holds the members of the group as the game last gave them, as a list of player keys. */
	static final String MEMBERS_KEY = "groupnames";

	/** The config keys of the plugin. In the client, these are calls to ConfigManager on the group of the plugin. */
	interface Settings
	{
		/** The keys that start with the prefix, without the name of the group. */
		List<String> keys(String prefix);

		@Nullable
		String get(String key);

		void set(String key, String value);

		void unset(String key);
	}

	interface Listener
	{
		/** The players of the roster changed: the name of each, with its account type. */
		default void roster(Map<String, HiscoreEndpoint> players)
		{
		}

		/** A lookup changed the numbers of the player. */
		default void updated(String player)
		{
		}

		/** The pass has checked {@code done} of its {@code total} players. It is over when both are equal. */
		default void progress(int done, int total)
		{
		}

		/** The members of the group that are tracked, by name. Empty when the game never gave a group. */
		default void group(List<String> members)
		{
		}
	}

	/** A tracked player: the name as the user or the game wrote it, and the hiscores of its account type. */
	@Value
	private static class Player
	{
		String name;
		HiscoreEndpoint type;
	}

	private final HiscoreClient hiscores;
	private final SnapshotStore store;
	private final ScheduledExecutorService scheduler;
	private final Clock clock;
	private final Settings settings;
	private Listener listener = new Listener()
	{
	};

	// Read and written on the scheduler only. A player is known by its key, SnapshotStore.fileName.
	private final Map<String, Player> roster = new HashMap<>();
	/** The players that the group added to the roster. */
	private final Set<String> group = new TreeSet<>();
	/** The members of the group, in the order of the game. */
	private final Set<String> members = new LinkedHashSet<>();
	private final Deque<String> queue = new ArrayDeque<>();
	private final Set<String> retried = new HashSet<>();
	private final Map<String, Instant> checked = new HashMap<>();
	@Nullable
	private String self;
	@Nullable
	private String viewing;
	private int done;
	private int total;
	private long gapMillis = GAP.toMillis();
	@Nullable
	private ScheduledFuture<?> pending;

	/** Reads the roster from the settings, on the scheduler, after the tasks given to it before. */
	Tracker(HiscoreClient hiscores, SnapshotStore store, ScheduledExecutorService scheduler, Clock clock, Settings settings)
	{
		this.hiscores = hiscores;
		this.store = store;
		this.scheduler = scheduler;
		this.clock = clock;
		this.settings = settings;
		scheduler.execute(this::load);
	}

	private void load()
	{
		for (String key : settings.keys(ROSTER_KEY))
		{
			String name = key.substring(ROSTER_KEY.length());
			try
			{
				roster.put(SnapshotStore.fileName(name), new Player(name, HiscoreEndpoint.valueOf(String.valueOf(settings.get(key)))));
			}
			catch (IllegalArgumentException e)
			{
				log.warn("Skipping the config key {}, which is not a player name with an account type", key);
			}
		}
		group.addAll(list(GROUP_KEY));
		members.addAll(list(MEMBERS_KEY));
	}

	private List<String> list(String key)
	{
		String value = settings.get(key);
		return value == null || value.isEmpty() ? Collections.emptyList() : Arrays.asList(value.split(","));
	}

	/** Tells the listener of each change from now on, and of the roster as it is. */
	void listen(Listener listener)
	{
		scheduler.execute(() ->
		{
			this.listener = listener;
			listener.roster(players());
			listener.group(members());
		});
	}

	/**
	 * At login. The logged-in player is always tracked: it joins the roster with the account type
	 * that the game gives, in place of a name the user added for it, and comes early in the pass
	 * that this starts.
	 */
	void start(String self, HiscoreEndpoint type)
	{
		String name = Text.toJagexName(self);
		String key = SnapshotStore.fileName(name);
		scheduler.execute(() ->
		{
			this.self = key;
			put(key, name, type);
			pass(order());
		});
	}

	/**
	 * The members of the group ironman, when the setting is on and the game has sent them. A new
	 * member joins the roster as Normal and is looked up. A player that the group added and that is
	 * no longer a member is removed with its history.
	 */
	void group(List<String> members)
	{
		Map<String, String> names = new LinkedHashMap<>();
		for (String member : members)
		{
			String name = Text.toJagexName(member);
			try
			{
				names.put(SnapshotStore.fileName(name), name);
			}
			catch (IllegalArgumentException e)
			{
				log.warn("Skipping the group member {}, which is not a player name", member);
			}
		}

		scheduler.execute(() ->
		{
			for (String key : new ArrayList<>(group))
			{
				if (!names.containsKey(key) && !key.equals(self))
				{
					forget(key);
				}
			}
			List<String> joined = new ArrayList<>();
			names.forEach((key, name) ->
			{
				if (!roster.containsKey(key))
				{
					group.add(key);
					put(key, name, HiscoreEndpoint.NORMAL);
					joined.add(key);
				}
			});
			save(GROUP_KEY, group);
			if (!this.members.equals(names.keySet()))
			{
				this.members.clear();
				this.members.addAll(names.keySet());
				save(MEMBERS_KEY, this.members);
			}
			listener.group(members());
			pass(joined);
		});
	}

	/**
	 * Tracks the name with the account type, in place of a tracked name that is the same player, and
	 * looks it up: at once, or at the end of the pass that is running.
	 *
	 * @throws IllegalArgumentException when the name is not a player name
	 */
	void add(String name, HiscoreEndpoint type)
	{
		String key = SnapshotStore.fileName(name);
		scheduler.execute(() ->
		{
			put(key, name, type);
			pass(Collections.singletonList(key));
		});
	}

	/** Stops tracking the player, and deletes its history. */
	void remove(String name)
	{
		String key = SnapshotStore.fileName(name);
		scheduler.execute(() ->
		{
			forget(key);
			save(GROUP_KEY, group);
		});
	}

	/** At logout and shutdown: what is left of the pass is dropped. A lookup in progress ends first. */
	void stop()
	{
		scheduler.execute(this::end);
	}

	/** Checks every player of the roster that was not checked a moment ago. */
	void refreshAll()
	{
		scheduler.execute(() -> pass(order()));
	}

	/** The player on screen comes first in the next pass. */
	void viewing(@Nullable String player)
	{
		String key = player == null ? null : SnapshotStore.fileName(player);
		scheduler.execute(() -> viewing = key);
	}

	/** Adds the players that are not in it yet to the pass that is running, or starts a pass with them. */
	private void pass(List<String> players)
	{
		boolean idle = done == total;
		if (idle)
		{
			retried.clear();
			gapMillis = GAP.toMillis();
			done = 0;
			total = 0;
		}
		for (String key : players)
		{
			if (!queue.contains(key))
			{
				queue.addLast(key);
				total++;
			}
		}
		listener.progress(done, total);
		if (idle)
		{
			next();
		}
	}

	/** The players not checked a moment ago: the player on screen, the logged-in player, the group, then the others. */
	private List<String> order()
	{
		Instant recent = clock.instant().minus(SKIP);
		return roster.keySet().stream()
			.filter(key -> !checked.getOrDefault(key, Instant.MIN).isAfter(recent))
			.sorted(Comparator.comparingInt(this::rank).thenComparing(Comparator.naturalOrder()))
			.collect(Collectors.toList());
	}

	private int rank(String key)
	{
		if (key.equals(viewing))
		{
			return 0;
		}
		if (key.equals(self))
		{
			return 1;
		}
		return group.contains(key) ? 2 : 3;
	}

	private void next()
	{
		pending = null;
		String key = queue.poll();
		while (key != null && !roster.containsKey(key))
		{
			settled();
			key = queue.poll();
		}
		if (key == null)
		{
			return;
		}

		Player player = roster.get(key);
		try
		{
			answered(key, player.getName(), hiscores.lookup(player.getName(), player.getType()));
		}
		catch (IOException e)
		{
			if (gapMillis == LIMIT.toMillis())
			{
				log.warn("The hiscores keep failing, so the pass stops", e);
				end();
				return;
			}
			failed(key, e);
		}
		later();
	}

	/** The answer is null for a player that is not on the hiscores, who counts as checked. */
	private void answered(String key, String name, @Nullable HiscoreResult result)
	{
		checked.put(key, clock.instant());
		if (result != null)
		{
			record(name, result);
		}
		gapMillis = GAP.toMillis();
		settled();
	}

	private void failed(String key, IOException error)
	{
		log.debug("The hiscores lookup of {} failed", key, error);
		gapMillis = Math.min(LIMIT.toMillis(), gapMillis * 2);
		if (retried.add(key))
		{
			queue.addLast(key);
		}
		else
		{
			settled();
		}
	}

	/** Writes the config only on a change, so that a login with the same name and type writes nothing. */
	private void put(String key, String name, HiscoreEndpoint type)
	{
		Player player = new Player(name, type);
		Player old = roster.put(key, player);
		if (player.equals(old))
		{
			return;
		}
		if (old != null && !old.getName().equals(name))
		{
			settings.unset(ROSTER_KEY + old.getName());
		}
		settings.set(ROSTER_KEY + name, type.name());
		listener.roster(players());
	}

	private void forget(String key)
	{
		Player player = roster.remove(key);
		if (player != null)
		{
			settings.unset(ROSTER_KEY + player.getName());
			listener.roster(players());
			listener.group(members());
		}
		checked.remove(key);
		group.remove(key);
		try
		{
			store.forget(key);
		}
		catch (IOException e)
		{
			log.warn("The history of {} could not be deleted", key, e);
		}
	}

	private Map<String, HiscoreEndpoint> players()
	{
		Map<String, HiscoreEndpoint> players = new HashMap<>();
		roster.values().forEach(player -> players.put(player.getName(), player.getType()));
		return players;
	}

	/** The names of the members of the group that are tracked. */
	private List<String> members()
	{
		return members.stream().filter(roster::containsKey).map(key -> roster.get(key).getName()).collect(Collectors.toList());
	}

	/** Writes the config only on a change. */
	private void save(String key, Set<String> keys)
	{
		String value = String.join(",", keys);
		String saved = settings.get(key);
		if (keys.isEmpty() && saved != null)
		{
			settings.unset(key);
		}
		else if (!keys.isEmpty() && !value.equals(saved))
		{
			settings.set(key, value);
		}
	}

	private void later()
	{
		if (!queue.isEmpty())
		{
			pending = scheduler.schedule(this::next, gapMillis, TimeUnit.MILLISECONDS);
		}
	}

	private void settled()
	{
		done++;
		listener.progress(done, total);
	}

	/** Drops what is left of the pass. The pass is over at the players it checked so far. */
	private void end()
	{
		queue.clear();
		if (pending != null)
		{
			pending.cancel(false);
			pending = null;
		}
		if (done < total)
		{
			total = done;
			listener.progress(done, total);
		}
	}

	private void record(String name, HiscoreResult result)
	{
		try
		{
			if (store.record(name, Snapshot.of(result)))
			{
				listener.updated(name);
			}
		}
		catch (IOException e)
		{
			log.warn("The history of {} could not be written", name, e);
		}
	}
}
