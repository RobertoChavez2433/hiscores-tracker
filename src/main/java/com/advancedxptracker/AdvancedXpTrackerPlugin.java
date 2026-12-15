package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.clan.ClanID;
import net.runelite.api.clan.ClanMember;
import net.runelite.api.clan.ClanSettings;
import net.runelite.api.events.ClanChannelChanged;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.RuneLite;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.ImageUtil;

/**
 * Builds the store, the tracker and the panel, and passes the login, the logout and the members
 * of the group ironman to the tracker.
 */
@Slf4j
@PluginDescriptor(
	name = "Hiscores Tracker",
	internalName = "hiscores-tracker",
	description = "Track the hiscores of you and your friends, with gains by day, week, month and year.",
	tags = {"hiscores", "stats", "tracking", "gains", "xp", "experience", "skills", "bosses", "clues"}
)
public class AdvancedXpTrackerPlugin extends Plugin
{
	/** The clue tiers have no sprite, so each shows the reward casket of its tier. */
	private static final Map<HiscoreSkill, Integer> CASKETS = Map.of(
		HiscoreSkill.CLUE_SCROLL_BEGINNER, ItemID.TRAIL_REWARD_CASKET_BEGINNER,
		HiscoreSkill.CLUE_SCROLL_EASY, ItemID.TRAIL_REWARD_CASKET_EASY,
		HiscoreSkill.CLUE_SCROLL_MEDIUM, ItemID.TRAIL_REWARD_CASKET_MEDIUM,
		HiscoreSkill.CLUE_SCROLL_HARD, ItemID.TRAIL_REWARD_CASKET_HARD,
		HiscoreSkill.CLUE_SCROLL_ELITE, ItemID.TRAIL_REWARD_CASKET_ELITE,
		HiscoreSkill.CLUE_SCROLL_MASTER, ItemID.TRAIL_REWARD_CASKET_MASTER);

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private ConfigManager configManager;

	@Inject
	private AdvancedXpTrackerConfig config;

	@Inject
	private HiscoreClient hiscoreClient;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private SpriteManager spriteManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private Gson gson;

	private volatile Tracker tracker;
	private TrackerPanel panel;
	private NavigationButton navButton;
	/** The account that is logged in, so that a world hop or a new region starts no pass. */
	private long account = -1;

	@Override
	protected void startUp() throws IOException
	{
		// Days begin at midnight where the player is, in the time zone of their computer.
		Clock clock = Clock.systemDefaultZone();
		Filepath dir = getPluginDirectory();
		Tracker.Settings settings = new Tracker.Settings()
		{
			@Override
			public List<String> keys(String prefix)
			{
				String group = AdvancedXpTrackerConfig.GROUP + ".";
				return configManager.getConfigurationKeys(group + prefix).stream()
					.map(key -> key.substring(group.length()))
					.collect(Collectors.toList());
			}

			@Override
			public String get(String key)
			{
				return configManager.getConfiguration(AdvancedXpTrackerConfig.GROUP, key);
			}

			@Override
			public void set(String key, String value)
			{
				configManager.setConfiguration(AdvancedXpTrackerConfig.GROUP, key, value);
			}

			@Override
			public void unset(String key)
			{
				configManager.unsetConfiguration(AdvancedXpTrackerConfig.GROUP, key);
			}
		};
		// The scheduler runs one task at a time, so the tracker reads the roster after this.
		executor.execute(() -> migrate(dir, settings, clock));

		SnapshotStore store = new SnapshotStore(dir, gson, clock);
		tracker = new Tracker(hiscoreClient, store, executor, clock, settings);
		panel = new TrackerPanel(store, tracker, executor, clock, this::icon, config);
		navButton = NavigationButton.builder()
			.tooltip("Hiscores Tracker")
			.icon(ImageUtil.loadImageResource(getClass(), "/icon.png"))
			.priority(5)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			account = client.getAccountHash();
			clientThread.invokeLater(this::login);
		}
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navButton);
		tracker.stop();
		tracker = null;
		account = -1;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN && client.getAccountHash() != account)
		{
			account = client.getAccountHash();
			clientThread.invokeLater(this::login);
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN && account != -1)
		{
			account = -1;
			tracker.stop();
		}
	}

	@Subscribe
	public void onClanChannelChanged(ClanChannelChanged event)
	{
		if (event.getClanId() == ClanID.GROUP_IRONMAN)
		{
			syncGroup();
		}
	}

	/** Turning the group setting on syncs the group at once, and turning it off hides the Group tab. */
	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (AdvancedXpTrackerConfig.GROUP.equals(event.getGroup()) && "trackGroupIronman".equals(event.getKey()))
		{
			clientThread.invokeLater(this::syncGroup);
			SwingUtilities.invokeLater(panel::tabs);
		}
	}

	private void syncGroup()
	{
		ClanSettings group = client.getClanSettings(ClanID.GROUP_IRONMAN);
		if (group != null && config.trackGroupIronman())
		{
			tracker.group(group.getMembers().stream().map(ClanMember::getName).collect(Collectors.toList()));
		}
	}

	/** Starts the tracker once the game knows the name of the player, which can be a few ticks after the login. */
	private boolean login()
	{
		Tracker tracker = this.tracker;
		if (tracker == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return true;
		}
		Player player = client.getLocalPlayer();
		if (player == null || player.getName() == null)
		{
			return false;
		}
		tracker.start(player.getName(), accountType());
		return true;
	}

	private HiscoreEndpoint accountType()
	{
		switch (client.getVarbitValue(VarbitID.IRONMAN))
		{
			case 1:
				return HiscoreEndpoint.IRONMAN;
			case 2:
				return HiscoreEndpoint.ULTIMATE_IRONMAN;
			case 3:
				return HiscoreEndpoint.HARDCORE_IRONMAN;
			default:
				return HiscoreEndpoint.NORMAL;
		}
	}

	private void migrate(Filepath dir, Tracker.Settings settings, Clock clock)
	{
		try
		{
			OldDataFile.migrate(new File(RuneLite.RUNELITE_DIR, OldDataFile.NAME), dir, gson, settings, clock.getZone());
		}
		catch (IOException e)
		{
			log.warn("The history of the old data file was not moved", e);
		}
	}

	private void icon(HiscoreSkill skill, JLabel label)
	{
		Integer casket = CASKETS.get(skill);
		if (casket == null)
		{
			spriteManager.getSpriteAsync(skill.getSpriteId(), 0, sprite -> fit(sprite, label));
		}
		else
		{
			AsyncBufferedImage image = itemManager.getImage(casket);
			image.onLoaded(() -> fit(image, label));
		}
	}

	private static void fit(BufferedImage image, JLabel label)
	{
		SwingUtilities.invokeLater(() ->
			label.setIcon(new ImageIcon(ImageUtil.resizeImage(image, label.getPreferredSize().width, label.getPreferredSize().height, true))));
	}

	@Provides
	AdvancedXpTrackerConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(AdvancedXpTrackerConfig.class);
	}
}
