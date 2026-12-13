package com.advancedxptracker;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreResult;

/**
 * Looks up the players of the roster on the hiscores, one at a time, and records each answer in
 * the store.
 *
 * <p>A pass runs at login and when the user clicks Refresh. It has one request in flight, and the
 * next request starts a fixed gap after the answer. A player asked for during a pass joins its end.</p>
 *
 * <p>The state of the tracker is kept on the scheduler, so the public methods only hand their work
 * to it and never block. A lookup runs on the scheduler with {@link HiscoreClient#lookup}, as the
 * chat commands of RuneLite do. {@link HiscoreClient#lookupAsync} is not used: its future never
 * completes when the hiscores answer with an error such as a 502.</p>
 */
@Slf4j
final class Tracker
{
	/** The wait between an answer and the next request. */
	static final Duration GAP = Duration.ofSeconds(1);

	interface Listener
	{
		/** A lookup changed the numbers of the player. */
		void updated(String player);

		/** The pass has checked {@code done} of its {@code total} players. It is over when both are equal. */
		void progress(int done, int total);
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
	private final Listener listener;

	// Read and written on the scheduler only, after the constructor. A player is known by its key, SnapshotStore.fileName.
	private final Map<String, Player> roster = new HashMap<>();
	private final Deque<String> queue = new ArrayDeque<>();
	@Nullable
	private String self;
	@Nullable
	private String viewing;
	private int done;
	private int total;

	/**
	 * @param roster each tracked name, as the user wrote it, with the hiscores of its account type
	 */
	Tracker(HiscoreClient hiscores, SnapshotStore store, ScheduledExecutorService scheduler, Listener listener,
		Map<String, HiscoreEndpoint> roster)
	{
		this.hiscores = hiscores;
		this.store = store;
		this.scheduler = scheduler;
		this.listener = listener;
		roster.forEach((name, type) -> this.roster.put(SnapshotStore.fileName(name), new Player(name, type)));
	}

	/**
	 * At login. The logged-in player is always tracked: it joins the roster with the account type
	 * that the game gives, in place of a name the user added for it, and comes early in the pass
	 * that this starts.
	 */
	void start(String self, HiscoreEndpoint type)
	{
		String key = SnapshotStore.fileName(self);
		scheduler.execute(() ->
		{
			this.self = key;
			roster.put(key, new Player(self, type));
			pass(order());
		});
	}

	/** Checks every player of the roster. */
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

	/** The player on screen, the logged-in player, then the others. */
	private List<String> order()
	{
		return roster.keySet().stream()
			.sorted(Comparator.comparingInt(this::rank).thenComparing(Comparator.naturalOrder()))
			.collect(Collectors.toList());
	}

	private int rank(String key)
	{
		if (key.equals(viewing))
		{
			return 0;
		}
		return key.equals(self) ? 1 : 2;
	}

	private void next()
	{
		String key = queue.poll();
		if (key == null)
		{
			return;
		}

		Player player = roster.get(key);
		try
		{
			// The answer is null for a player that is not on the hiscores, who counts as checked.
			HiscoreResult result = hiscores.lookup(player.getName(), player.getType());
			if (result != null)
			{
				record(player.getName(), result);
			}
		}
		catch (IOException e)
		{
			log.warn("The hiscores lookup of {} failed", key, e);
		}
		done++;
		listener.progress(done, total);
		if (!queue.isEmpty())
		{
			scheduler.schedule(this::next, GAP.toMillis(), TimeUnit.MILLISECONDS);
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
