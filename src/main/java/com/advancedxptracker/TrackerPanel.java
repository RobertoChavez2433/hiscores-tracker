package com.advancedxptracker;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.LongFunction;
import javax.annotation.Nullable;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.ScrollPaneConstants;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;
import net.runelite.client.plugins.hiscore.HiscorePlugin;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.IconTextField;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.util.ImageUtil;

/**
 * The side panel: a search bar that adds a player, the player picker, the period, a summary of
 * what changed in it, then the skills, bosses, clues and activities of the player. Each part
 * collapses from its title. With the group setting on, a Group tab shows what each member of the
 * group gained in the period, and what the group gained together.
 *
 * <p>The panel holds no data of its own. It builds a {@link PlayerView} off the client thread for
 * the player and the period on screen, and paints it again when the tracker says that the numbers
 * of that player changed. Its buttons add, remove and refresh players through the tracker, which
 * tells it the roster and the progress of a pass. The rows are made once and only their text
 * changes.</p>
 *
 * <p>Each number column is as wide as its widest value on screen and sits against the right edge.
 * Its numbers start at the same left edge, on the first digit, and a sign hangs to the left. Only
 * the XP of a skill is a full figure; the other numbers are short: the full figure below 10,000,
 * then 12.3k, 104k, 1.23M, 200M, 4.80B.</p>
 */
@Slf4j
class TrackerPanel extends PluginPanel implements Tracker.Listener
{
	/** Puts the sprite of an entry on a label, now or later on the client thread. */
	interface Icons
	{
		void show(HiscoreSkill skill, JLabel label);
	}

	private static final Color GAIN = ColorScheme.GRAND_EXCHANGE_PRICE;
	private static final int ICON = 16;
	/** The icon of a skill and of a boss. */
	private static final int BIG_ICON = 20;
	/** The account types that a player can be added with, with the icons of the Hiscore plugin of RuneLite. */
	private static final Map<HiscoreEndpoint, ImageIcon> TYPES = new EnumMap<>(HiscoreEndpoint.class);
	/** The name of the player in the picker, larger than the rest of the panel. */
	private static final Font NAME_FONT = FontManager.getRunescapeFont().deriveFont(20f);
	/** The total level icon of the game, before the total level, XP and rank of the player. */
	private static final ImageIcon TOTAL_LEVEL = new ImageIcon(ImageUtil.loadImageResource(TrackerPanel.class, "/skill_icons_small/overall.png"));
	/** The name of each account type on its button. */
	private static final Map<HiscoreEndpoint, String> TYPE_NAMES = new EnumMap<>(HiscoreEndpoint.class);
	/** Which players each account type is for, under the buttons. */
	private static final Map<HiscoreEndpoint, String> TYPE_HINTS = new EnumMap<>(HiscoreEndpoint.class);
	/**
	 * The content of the scroll pane, as wide as the side panel: the scroll pane has no horizontal
	 * bar, so a wider content would be cut off at the edge.
	 */
	private static final class Fitted extends JPanel implements Scrollable
	{
		Fitted()
		{
			super(new BorderLayout());
		}

		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction)
		{
			return visible.height;
		}

		@Override
		public boolean getScrollableTracksViewportWidth()
		{
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight()
		{
			return false;
		}
	}

	/** The arrow of a level gained. It is drawn because the arrow of the RuneScape font sits below the middle of the line. */
	private static final Icon LEVEL_UP = arrow(9);
	/** Names that are too long for a row. Clue names are made from the tier. */
	private static final Map<HiscoreSkill, String> SHORT_NAMES = new EnumMap<>(HiscoreSkill.class);

	static
	{
		for (HiscoreEndpoint type : new HiscoreEndpoint[]{
			HiscoreEndpoint.NORMAL, HiscoreEndpoint.IRONMAN, HiscoreEndpoint.HARDCORE_IRONMAN, HiscoreEndpoint.ULTIMATE_IRONMAN})
		{
			TYPES.put(type, new ImageIcon(ImageUtil.loadImageResource(HiscorePlugin.class, type.name().toLowerCase(Locale.ROOT) + ".png")));
		}
		TYPE_NAMES.put(HiscoreEndpoint.NORMAL, "Normal");
		TYPE_NAMES.put(HiscoreEndpoint.IRONMAN, "Ironman");
		TYPE_NAMES.put(HiscoreEndpoint.HARDCORE_IRONMAN, "Hardcore");
		TYPE_NAMES.put(HiscoreEndpoint.ULTIMATE_IRONMAN, "Ultimate");
		// A group ironman is only on the main hiscores, and a hardcore who died is frozen on the hardcore ones.
		TYPE_HINTS.put(HiscoreEndpoint.NORMAL, "Main hiscores. Also group ironmen.");
		TYPE_HINTS.put(HiscoreEndpoint.IRONMAN, "Also a hardcore who has died.");
		TYPE_HINTS.put(HiscoreEndpoint.HARDCORE_IRONMAN, "Stops counting if they die.");
		TYPE_HINTS.put(HiscoreEndpoint.ULTIMATE_IRONMAN, "Ultimate ironman hiscores.");
		SHORT_NAMES.put(HiscoreSkill.BOUNTY_HUNTER_HUNTER, "BH hunter");
		SHORT_NAMES.put(HiscoreSkill.BOUNTY_HUNTER_ROGUE, "BH rogue");
		SHORT_NAMES.put(HiscoreSkill.LAST_MAN_STANDING, "LMS");
		SHORT_NAMES.put(HiscoreSkill.PVP_ARENA_RANK, "PvP Arena");
		SHORT_NAMES.put(HiscoreSkill.SOUL_WARS_ZEAL, "SW zeal");
		SHORT_NAMES.put(HiscoreSkill.COLLECTIONS_LOGGED, "Coll. log");
	}
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter DAY_OF_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	private final SnapshotStore store;
	private final Tracker tracker;
	private final Executor executor;
	private final Clock clock;
	private final Icons icons;
	private final AdvancedXpTrackerConfig config;

	private final MaterialTabGroup tabs = new MaterialTabGroup();
	private final MaterialTab playersTab = new MaterialTab("Players", tabs, null);
	private final IconTextField search = new IconTextField();
	private final JLabel addQuestion = small(ColorScheme.TEXT_COLOR);
	private final Map<HiscoreEndpoint, JButton> typeButtons = new EnumMap<>(HiscoreEndpoint.class);
	private final JLabel typeHint = small(ColorScheme.LIGHT_GRAY_COLOR);
	private final JButton addButton = new JButton("Add");
	private final JComboBox<String> picker = new JComboBox<>();
	private final JButton remove = new JButton("−");
	private final JLabel removeQuestion = small(ColorScheme.TEXT_COLOR);
	private final JButton refresh = new JButton("↻");
	private final JLabel subtitle = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
	private final Map<PlayerView.Span, JButton> periods = new EnumMap<>(PlayerView.Span.class);
	private final JButton previous = new JButton("‹");
	private final JButton next = new JButton("›");
	private final JLabel range = new JLabel("", SwingConstants.CENTER);
	private final JButton fold = foldButton();
	private final JLabel total = label(FontManager.getRunescapeFont(), GAIN);
	private final JPanel summary = rows();
	private final JPanel body = new JPanel(new DynamicGridLayout(0, 1));
	private final JPanel content = new Fitted();
	private final JScrollPane scroll;
	/** The rows of the header, each with the gap above it, so that a hidden row leaves no gap. */
	private final JPanel tabsRow;
	private final JPanel searchRow;
	private final JPanel typeRow;
	private final JPanel pickRow;
	private final JPanel removeRow;
	private final JPanel subtitleRow;
	private final JButton groupFold = foldButton();
	private final JLabel groupTotal = label(FontManager.getRunescapeFont(), GAIN);
	private final JPanel memberRows = rows();
	private final JPanel groupGains = rows();
	private final JPanel groupBody = new JPanel(new DynamicGridLayout(0, 1));
	private final Map<HiscoreSkill, SkillRow> skills = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, BossCell> bosses = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, ScoreRow> clues = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, ScoreRow> activities = new EnumMap<>(HiscoreSkill.class);

	/** The roster, by name, sorted for the picker. */
	private Map<String, HiscoreEndpoint> roster = Collections.emptyMap();
	/** The members of the group that are tracked, by name. */
	private List<String> members = Collections.emptyList();
	private boolean groupTab;
	/** The account type that the search bar adds a player with. */
	private HiscoreEndpoint type = HiscoreEndpoint.NORMAL;
	/** The player that the name in the search bar is, so that a tracked player's type is picked once as it is typed. */
	/** The tracked player that the name in the search bar is, as the roster writes it. */
	@Nullable
	private String typedTracked;
	/** Why the name in the search bar was not added. */
	@Nullable
	private String error;
	private PlayerView.Span period = PlayerView.Span.DAY;
	private int back;
	@Nullable
	private PlayerView shown;
	/** The progress of the pass that is running, in place of the subtitle. */
	@Nullable
	private String checking;
	/** A player just added, to be picked when the roster holds it. */
	@Nullable
	private String added;
	/** The picker is being refilled, so its changes of selection are not the user's. */
	private boolean filling;

	TrackerPanel(SnapshotStore store, Tracker tracker, Executor executor, Clock clock, Icons icons, AdvancedXpTrackerConfig config)
	{
		super(false);
		this.store = store;
		this.tracker = tracker;
		this.executor = executor;
		this.clock = clock;
		this.icons = icons;
		this.config = config;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		tabsRow = gap(tabs);
		searchRow = gap(search);
		typeRow = gap(addCard());
		pickRow = gap(pickRow());
		removeRow = gap(removeConfirm());
		subtitleRow = gap(subtitle);
		add(header(), BorderLayout.NORTH);

		body.setBackground(ColorScheme.DARK_GRAY_COLOR);
		body.setBorder(new EmptyBorder(0, 4, 12, 4));
		JPanel skillRows = rows();
		// Rows of three: each row is as tall as its tallest cell, and the three columns are equal.
		JPanel bossGrid = new JPanel(new DynamicGridLayout(0, 1, 0, 2));
		bossGrid.setOpaque(false);
		JPanel clueRows = rows();
		JPanel activityRows = rows();
		JPanel bossRow = null;
		for (HiscoreSkill skill : HiscoreSkill.values())
		{
			if (skill.getType() == HiscoreSkillType.SKILL)
			{
				skillRows.add(put(skills, skill, new SkillRow(skill)));
			}
			else if (skill.getType() == HiscoreSkillType.BOSS)
			{
				if (bosses.size() % 3 == 0)
				{
					bossRow = new JPanel(new GridLayout(1, 3, 2, 0));
					bossRow.setOpaque(false);
					bossGrid.add(bossRow);
				}
				bossRow.add(put(bosses, skill, new BossCell(skill)));
			}
			else if (skill.getType() == HiscoreSkillType.ACTIVITY)
			{
				boolean clue = PlayerView.isClue(skill);
				(clue ? clueRows : activityRows).add(put(clue ? clues : activities, skill, new ScoreRow(skill)));
			}
		}
		fold.addActionListener(e ->
		{
			config.summaryFolded(!config.summaryFolded());
			if (shown != null)
			{
				summarize(shown);
				revalidate();
				repaint();
			}
		});
		body.add(foldRow(fold, total));
		body.add(summary);
		body.add(section("Skills", "Level · gained · XP", skillRows));
		body.add(section("Bosses", "Kills · gained", bossGrid));
		body.add(section("Clues", "Completed · gained", clueRows));
		body.add(section("Activities", "Score · gained", activityRows));

		groupBody.setBackground(ColorScheme.DARK_GRAY_COLOR);
		groupBody.setBorder(new EmptyBorder(0, 4, 12, 4));
		groupFold.addActionListener(e ->
		{
			memberRows.setVisible(!memberRows.isVisible());
			groupFold.setText((memberRows.isVisible() ? "▾" : "▸") + groupFold.getText().substring(1));
		});
		// A wrapper, because DynamicGridLayout makes room for a hidden child.
		JPanel membersPart = new JPanel(new BorderLayout());
		membersPart.setOpaque(false);
		membersPart.add(foldRow(groupFold, groupTotal), BorderLayout.NORTH);
		membersPart.add(memberRows, BorderLayout.CENTER);
		groupBody.add(membersPart);
		groupBody.add(section("Group gains", "Gained · top member", groupGains));

		content.add(body, BorderLayout.NORTH);
		scroll = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		scroll.setVisible(false);
		add(scroll, BorderLayout.CENTER);
		tracker.listen(this);
	}

	@Override
	public void roster(Map<String, HiscoreEndpoint> players)
	{
		SwingUtilities.invokeLater(() -> players(players));
	}

	@Override
	public void updated(String player)
	{
		SwingUtilities.invokeLater(() ->
		{
			Object selected = groupTab ? null : picker.getSelectedItem();
			String key = SnapshotStore.fileName(player);
			if (selected != null ? key.equals(SnapshotStore.fileName(selected.toString()))
				: groupTab && members.stream().anyMatch(member -> key.equals(SnapshotStore.fileName(member))))
			{
				load();
			}
		});
	}

	@Override
	public void group(List<String> members)
	{
		SwingUtilities.invokeLater(() ->
		{
			this.members = members;
			tabs();
			if (groupTab)
			{
				load();
			}
		});
	}

	/** Shows the Group tab when the setting is on and the group has a tracked member, else the Players tab. */
	void tabs()
	{
		boolean shown = config.trackGroupIronman() && !members.isEmpty();
		tabsRow.setVisible(shown);
		if (!shown && groupTab)
		{
			tabs.select(playersTab);
		}
		revalidate();
	}

	@Override
	public void progress(int done, int total)
	{
		SwingUtilities.invokeLater(() ->
		{
			checking = done < total ? "Checking " + (done + 1) + " of " + total : null;
			subtitle();
		});
	}

	/** Tracks a player, and picks it when the tracker has it. */
	void add(String name, HiscoreEndpoint type)
	{
		tracker.add(name, type);
		if (type == roster.get(name) && roster.keySet().stream().anyMatch(name::equals))
		{
			// The roster does not change, so it is shown at once.
			added = null;
			if (!name.equals(picker.getSelectedItem()))
			{
				picker.setSelectedItem(name);
			}
		}
		else
		{
			added = name;
		}
	}

	void players(Map<String, HiscoreEndpoint> players)
	{
		Object selected = picker.getSelectedItem();
		Object pick = selected;
		if (added != null && players.containsKey(added))
		{
			pick = added;
			added = null;
		}
		roster = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		roster.putAll(players);
		filling = true;
		picker.removeAllItems();
		roster.keySet().forEach(picker::addItem);
		if (pick != null)
		{
			picker.setSelectedItem(pick);
		}
		filling = false;
		remove.setEnabled(!roster.isEmpty());
		card();
		removeRow.setVisible(false);
		scroll.setVisible(!roster.isEmpty());
		subtitle();
		tabs();
		if (!Objects.equals(selected, picker.getSelectedItem()))
		{
			picked();
		}
	}

	private void picked()
	{
		back = 0;
		tracker.viewing((String) picker.getSelectedItem());
		load();
	}

	/** Builds the view of the player and the period on screen off the client thread, then paints it. */
	private void load()
	{
		if (groupTab)
		{
			loadGroup();
			return;
		}
		String name = (String) picker.getSelectedItem();
		if (name == null)
		{
			return;
		}
		HiscoreEndpoint type = roster.get(name);
		PlayerView.Span period = this.period;
		int back = this.back;
		executor.execute(() ->
		{
			try
			{
				PlayerView view = PlayerView.of(store, name, type, period, back, LocalDate.now(clock));
				SwingUtilities.invokeLater(() ->
				{
					// A view that the user moved away from while it was built is dropped.
					if (name.equals(picker.getSelectedItem()) && period == this.period && back == this.back)
					{
						show(view);
					}
				});
			}
			catch (IOException e)
			{
				log.warn("Could not read the history of {}", name, e);
			}
		});
	}

	/** Builds the view of each tracked member of the group off the client thread, then paints them. */
	private void loadGroup()
	{
		Map<String, HiscoreEndpoint> group = new TreeMap<>();
		members.stream().filter(roster::containsKey).forEach(member -> group.put(member, roster.get(member)));
		PlayerView.Span period = this.period;
		int back = this.back;
		executor.execute(() ->
		{
			try
			{
				List<PlayerView> views = new ArrayList<>();
				for (Map.Entry<String, HiscoreEndpoint> member : group.entrySet())
				{
					views.add(PlayerView.of(store, member.getKey(), member.getValue(), period, back, LocalDate.now(clock)));
				}
				SwingUtilities.invokeLater(() ->
				{
					if (groupTab && period == this.period && back == this.back && !views.isEmpty())
					{
						showGroup(views);
					}
				});
			}
			catch (IOException e)
			{
				log.warn("Could not read the history of the group", e);
			}
		});
	}

	/** The period buttons, the days shown from the given first day, and the arrows, for a view of the period. */
	private void period(PlayerView view, LocalDate first, boolean earlier)
	{
		periods.forEach((period, button) ->
		{
			boolean on = period == view.getPeriod();
			button.setBackground(on ? ColorScheme.BRAND_ORANGE : ColorScheme.DARKER_GRAY_HOVER_COLOR);
			button.setForeground(on ? ColorScheme.DARKER_GRAY_COLOR : Color.WHITE);
		});
		range.setText(range(view, first));
		previous.setEnabled(earlier);
		next.setEnabled(view.getBack() > 0);
	}

	void show(PlayerView view)
	{
		shown = view;
		subtitle();
		period(view, view.getFirst(), view.isEarlier());
		summarize(view);

		skills.forEach((skill, row) -> row.show(view, skill));
		bosses.forEach((skill, cell) -> cell.show(view, skill));
		for (Map<HiscoreSkill, ScoreRow> rows : Arrays.asList(clues, activities))
		{
			List<JLabel> scores = new ArrayList<>();
			List<JLabel> gains = new ArrayList<>();
			rows.forEach((skill, row) ->
			{
				row.show(view, skill);
				scores.add(row.score);
				gains.add(row.gain);
			});
			column(scores);
			column(gains);
		}
		revalidate();
		repaint();
	}

	/**
	 * The progress of a pass while it runs, else why the name in the search bar was not added, else
	 * the account type, total level, total XP and overall rank of the player on screen.
	 */
	private void subtitle()
	{
		subtitle.setForeground(error != null ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
		subtitle.setIcon(null);
		subtitle.setToolTipText(null);
		if (checking != null)
		{
			subtitle.setText(checking);
		}
		else if (error != null)
		{
			subtitle.setText(error);
		}
		else if (roster.isEmpty())
		{
			subtitle.setText("Add a player with the search bar");
		}
		else if (shown == null)
		{
			subtitle.setText("");
		}
		else
		{
			Skill overall = shown.getLatest().get(HiscoreSkill.OVERALL);
			subtitle.setIcon(TOTAL_LEVEL);
			subtitle.setToolTipText(shown.getType().getName());
			subtitle.setText(overall == null ? "No hiscores yet"
				: "Total " + full(overall.getLevel()) + " · " + brief(overall.getExperience()) + " XP"
				+ (overall.getRank() > 0 ? " · #" + full(overall.getRank()) : ""));
		}
	}

	/** The title, the total XP gain and the rows of what changed in the period, unless the summary is folded. */
	private void summarize(PlayerView view)
	{
		String title = title(view);
		boolean folded = config.summaryFolded();
		fold.setText((folded ? "▸ " : "▾ ") + title);
		xp(total, view.getGains().get(HiscoreSkill.OVERALL));
		summary.removeAll();
		if (!folded)
		{
			List<JLabel[]> levelUps = new ArrayList<>();
			changes(summary, view.changed(), title, (skill, gain) -> change(view, skill, gain, levelUps));
			lineUp(levelUps);
		}
	}

	/** "Today", "This week", or "That week" for an earlier week. */
	private static String title(PlayerView view)
	{
		String period = view.getPeriod().name().toLowerCase(Locale.ROOT);
		return view.getBack() > 0 ? "That " + period : view.getPeriod() == PlayerView.Span.DAY ? "Today" : "This " + period;
	}

	private static void xp(JLabel total, @Nullable Long gain)
	{
		String xp = plus(gain, TrackerPanel::brief);
		total.setText(xp.isEmpty() ? "No XP gained" : xp + " XP");
		total.setForeground(xp.isEmpty() ? ColorScheme.LIGHT_GRAY_COLOR : GAIN);
	}

	/** A row for each entry that changed, the gains in one column. */
	private static void changes(JPanel rows, List<HiscoreSkill> changed, String title, BiFunction<HiscoreSkill, JLabel, JPanel> change)
	{
		rows.removeAll();
		if (changed.isEmpty())
		{
			JLabel none = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
			none.setText("No gains " + title.toLowerCase(Locale.ROOT));
			rows.add(row(none));
			return;
		}
		List<JLabel> gains = new ArrayList<>();
		for (HiscoreSkill skill : changed)
		{
			JLabel gain = label(FontManager.getRunescapeFont(), GAIN);
			gains.add(gain);
			rows.add(change.apply(skill, gain));
		}
		column(gains);
	}

	/**
	 * A row of the summary. A skill shows its exact XP gain and its level, with the new level when a
	 * level was gained. A boss shows the kills gained and the new total, and a clue tier or an
	 * activity the score gained, the new total and its name.
	 */
	private JPanel change(PlayerView view, HiscoreSkill skill, JLabel gain, List<JLabel[]> levelUps)
	{
		long value = view.getGains().get(skill);
		Skill end = view.getEnd().get(skill);
		JLabel detail = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
		JLabel levelUp = label(FontManager.getRunescapeFont(), GAIN);
		if (skill.getType() == HiscoreSkillType.SKILL)
		{
			gain.setText(signed(value, TrackerPanel::full));
			Skill start = view.getStart() == null ? null : view.getStart().get(skill);
			int from = start == null ? end.getLevel() : start.getLevel();
			detail.setText("XP · lvl " + from);
			if (end.getLevel() > from)
			{
				levelUp.setIcon(LEVEL_UP);
				levelUp.setText(String.valueOf(end.getLevel()));
				levelUps.add(new JLabel[]{detail, levelUp});
			}
		}
		else
		{
			gain.setText(signed(value, TrackerPanel::brief));
			detail.setText(brief(end.getLevel()) + " " + (end.getLevel() == 1 && skill.getType() == HiscoreSkillType.BOSS ? "kill" : unit(skill)));
		}

		JPanel row = row(icon(skill, BIG_ICON));
		row.setToolTipText(skill.getName());
		JPanel text = line();
		// With no level gained, the text takes the rest of the row and ends in an ellipsis when it is too long.
		if (levelUp.getText().isEmpty())
		{
			text.add(detail, BorderLayout.CENTER);
		}
		else
		{
			text.add(detail, BorderLayout.WEST);
			text.add(levelUp, BorderLayout.CENTER);
		}
		JPanel numbers = line();
		numbers.add(gain, BorderLayout.WEST);
		numbers.add(text, BorderLayout.CENTER);
		row.add(numbers, BorderLayout.CENTER);
		return row;
	}

	/**
	 * The arrows of the levels gained grow, so that each new level starts where the others do,
	 * after the longest of the levels before them.
	 */
	private static void lineUp(List<JLabel[]> levelUps)
	{
		int widest = 0;
		for (JLabel[] pair : levelUps)
		{
			widest = Math.max(widest, width(pair[0]));
		}
		for (JLabel[] pair : levelUps)
		{
			pair[1].setIcon(arrow(LEVEL_UP.getIconWidth() + widest - width(pair[0])));
		}
	}

	private static int width(JLabel label)
	{
		return label.getFontMetrics(label.getFont()).stringWidth(label.getText());
	}

	/** An arrow of the given width, its head on the right. */
	private static Icon arrow(int width)
	{
		return new Icon()
		{
			@Override
			public void paintIcon(Component c, Graphics g, int x, int y)
			{
				g.setColor(GAIN);
				g.drawLine(x, y + 3, x + width - 1, y + 3);
				g.drawLine(x + width - 4, y, x + width - 1, y + 3);
				g.drawLine(x + width - 4, y + 6, x + width - 1, y + 3);
			}

			@Override
			public int getIconWidth()
			{
				return width;
			}

			@Override
			public int getIconHeight()
			{
				return 7;
			}
		};
	}

	private static JPanel row(JLabel first)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(4, 8, 4, 8));
		row.add(first, BorderLayout.WEST);
		return row;
	}

	private static String range(PlayerView view, LocalDate first)
	{
		LocalDate last = view.getLast();
		if (first.equals(last))
		{
			return view.getBack() == 0 ? "Today" : DAY.format(last);
		}
		if (first.getYear() != last.getYear())
		{
			return DAY_OF_YEAR.format(first) + " – " + DAY_OF_YEAR.format(last);
		}
		return (first.getMonth() == last.getMonth() ? String.valueOf(first.getDayOfMonth()) : DAY.format(first)) + " – " + DAY.format(last);
	}

	/**
	 * Each member with what they gained in the period, then what the group gained together. The
	 * period starts at the earliest start of the members.
	 */
	private void showGroup(List<PlayerView> views)
	{
		PlayerView first = views.get(0);
		period(first, views.stream().map(PlayerView::getFirst).min(Comparator.naturalOrder()).orElseThrow(),
			views.stream().anyMatch(PlayerView::isEarlier));
		String title = title(first);
		groupFold.setText((memberRows.isVisible() ? "▾ " : "▸ ") + title);

		Map<HiscoreSkill, Long> sums = new EnumMap<>(HiscoreSkill.class);
		Map<HiscoreSkill, PlayerView> top = new EnumMap<>(HiscoreSkill.class);
		for (PlayerView view : views)
		{
			view.getGains().forEach((skill, gain) ->
			{
				sums.merge(skill, gain, Long::sum);
				if (!top.containsKey(skill) || gain > top.get(skill).getGains().get(skill))
				{
					top.put(skill, view);
				}
			});
		}
		xp(groupTotal, sums.get(HiscoreSkill.OVERALL));

		memberRows.removeAll();
		List<JLabel> gains = new ArrayList<>();
		views.stream()
			.sorted(Comparator.comparingLong((PlayerView view) -> view.getGains().getOrDefault(HiscoreSkill.OVERALL, 0L)).reversed())
			.forEach(view -> memberRows.add(member(view, title, gains)));
		column(gains);
		changes(groupGains, PlayerView.changed(sums), title, (skill, gain) ->
		{
			gain.setText(signed(sums.get(skill), TrackerPanel::brief));
			JLabel detail = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
			// The column title says that the name is the top member, so the row has room for it.
			detail.setText(unit(skill) + " · " + top.get(skill).getName());
			JPanel row = row(icon(skill, BIG_ICON));
			row.setToolTipText(skill.getName());
			JPanel numbers = line();
			numbers.add(gain, BorderLayout.WEST);
			numbers.add(detail, BorderLayout.CENTER);
			row.add(numbers, BorderLayout.CENTER);
			return row;
		});
		revalidate();
		repaint();
	}

	/** A member: the name and the XP gained, then the levels, kills and clues gained. A click shows the member. */
	private JPanel member(PlayerView view, String title, List<JLabel> gains)
	{
		JLabel name = label(FontManager.getRunescapeFont(), Color.WHITE);
		name.setText(view.getName());
		JLabel xp = label(FontManager.getRunescapeFont(), GAIN);
		xp.setText(plus(view.getGains().get(HiscoreSkill.OVERALL), TrackerPanel::brief));
		if (!xp.getText().isEmpty())
		{
			xp.setText(xp.getText() + " XP");
			gains.add(xp);
		}
		int levels = 0;
		long kills = 0;
		for (Map.Entry<HiscoreSkill, Long> gain : view.getGains().entrySet())
		{
			HiscoreSkill skill = gain.getKey();
			if (skill.getType() == HiscoreSkillType.SKILL && view.getStart().get(skill) != null)
			{
				levels += view.getEnd().get(skill).getLevel() - view.getStart().get(skill).getLevel();
			}
			else if (skill.getType() == HiscoreSkillType.BOSS)
			{
				kills += gain.getValue();
			}
		}
		long clueGain = view.getGains().getOrDefault(HiscoreSkill.CLUE_SCROLL_ALL, 0L);
		List<String> parts = new ArrayList<>();
		if (levels > 0)
		{
			parts.add(levels + (levels == 1 ? " level" : " levels"));
		}
		if (kills > 0)
		{
			parts.add(brief(kills) + " kills");
		}
		if (clueGain > 0)
		{
			parts.add(clueGain + (clueGain == 1 ? " clue" : " clues"));
		}
		String lower = title.toLowerCase(Locale.ROOT);
		JLabel detail = small(ColorScheme.LIGHT_GRAY_COLOR);
		detail.setText(!parts.isEmpty() ? String.join(" · ", parts) : xp.getText().isEmpty() ? "No gains " + lower : "");

		JPanel top = line();
		top.add(name, BorderLayout.CENTER);
		top.add(xp, BorderLayout.EAST);
		JPanel lines = new JPanel(new GridLayout(2, 1));
		lines.setOpaque(false);
		lines.add(top);
		lines.add(detail);
		JPanel row = new JPanel(new BorderLayout());
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(3, 8, 3, 8));
		row.add(lines, BorderLayout.CENTER);
		row.setToolTipText("Show " + view.getName());
		row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		row.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				open(view.getName());
			}
		});
		return row;
	}

	/** Shows the player on the Players tab. */
	void open(String name)
	{
		tabs.select(playersTab);
		picker.setSelectedItem(name);
	}

	private JPanel header()
	{
		JPanel header = new JPanel();
		header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
		header.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		header.setBorder(new EmptyBorder(2, 8, 8, 8));

		tabs.setLayout(new GridLayout(1, 2));
		MaterialTab group = new MaterialTab("Group", tabs, null);
		playersTab.setOnSelectEvent(() -> tab(false));
		group.setOnSelectEvent(() -> tab(true));
		tabs.addTab(playersTab);
		tabs.addTab(group);
		tabs.select(playersTab);
		tabsRow.setVisible(false);
		header.add(tabsRow);

		search.setIcon(IconTextField.Icon.SEARCH);
		search.setPreferredSize(new Dimension(0, 30));
		search.setBackground(ColorScheme.DARK_GRAY_COLOR);
		search.setHoverBackgroundColor(ColorScheme.DARK_GRAY_HOVER_COLOR);
		search.addActionListener(e -> addSearched());
		search.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				typed();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				typed();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				typed();
			}
		});
		placeholder(search, "Add a player");
		header.add(searchRow);

		typeRow.setVisible(false);
		header.add(typeRow);

		header.add(pickRow);
		removeRow.setVisible(false);
		header.add(removeRow);
		header.add(subtitleRow);

		JPanel periodButtons = new JPanel(new GridLayout(1, 0, 2, 0));
		periodButtons.setOpaque(false);
		for (PlayerView.Span period : PlayerView.Span.values())
		{
			String label = period.name().charAt(0) + period.name().substring(1).toLowerCase(Locale.ROOT);
			JButton button = new JButton(label);
			button.setFocusable(false);
			button.setMargin(new Insets(2, 2, 2, 2));
			button.addActionListener(e ->
			{
				this.period = period;
				back = 0;
				load();
			});
			periods.put(period, button);
			periodButtons.add(button);
		}
		header.add(gap(periodButtons));

		JPanel nav = new JPanel(new BorderLayout());
		nav.setOpaque(false);
		previous.setToolTipText("Earlier");
		previous.addActionListener(e ->
		{
			back++;
			load();
		});
		next.setToolTipText("Later");
		next.addActionListener(e ->
		{
			back--;
			load();
		});
		for (JButton button : new JButton[]{previous, next})
		{
			button.setFocusable(false);
			button.setPreferredSize(new Dimension(28, 22));
		}
		next.setEnabled(false);
		nav.add(previous, BorderLayout.WEST);
		nav.add(range, BorderLayout.CENTER);
		nav.add(next, BorderLayout.EAST);
		header.add(gap(nav));
		return header;
	}

	/** The picker, then the buttons that remove the player and look up every player again. */
	private JPanel pickRow()
	{
		picker.setFocusable(false);
		picker.setFont(NAME_FONT);
		// The list draws each name with its own renderer, so the renderer is given the font too.
		ListCellRenderer<? super String> look = picker.getRenderer();
		picker.setRenderer((list, value, index, selected, focused) ->
		{
			Component name = look.getListCellRendererComponent(list, value, index, selected, focused);
			name.setFont(NAME_FONT);
			return name;
		});
		picker.addActionListener(e ->
		{
			if (!filling)
			{
				picked();
			}
		});
		remove.setToolTipText("Remove the player and its history");
		remove.setEnabled(false);
		remove.addActionListener(e ->
		{
			removeQuestion.setText("Remove " + picker.getSelectedItem() + " and its history?");
			removeRow.setVisible(!removeRow.isVisible());
			revalidate();
		});
		refresh.setToolTipText("Look up every player again");
		refresh.addActionListener(e -> tracker.refreshAll());
		JPanel buttons = new JPanel(new GridLayout(1, 0, 2, 0));
		buttons.setOpaque(false);
		for (JButton button : new JButton[]{remove, refresh})
		{
			button.setFocusable(false);
			button.setMargin(new Insets(0, 0, 0, 0));
			button.setPreferredSize(new Dimension(24, 24));
			buttons.add(button);
		}
		JPanel row = new JPanel(new BorderLayout(4, 0));
		row.setOpaque(false);
		row.add(picker, BorderLayout.CENTER);
		row.add(buttons, BorderLayout.EAST);
		return row;
	}

	/**
	 * What shows under the search bar while a name is typed: the account type to look the player up
	 * with, what it is for, and the buttons that add the player or let it be. For a name that is
	 * tracked, its type is picked, and the button saves the type picked in its place.
	 */
	private JPanel addCard()
	{
		JPanel grid = new JPanel(new GridLayout(2, 2, 2, 2));
		grid.setOpaque(false);
		TYPES.forEach((type, icon) ->
		{
			JButton button = new JButton(TYPE_NAMES.get(type), icon);
			button.setFocusable(false);
			button.setHorizontalAlignment(SwingConstants.LEFT);
			button.setMargin(new Insets(3, 6, 3, 6));
			button.setIconTextGap(6);
			button.setToolTipText(type.getName());
			button.addActionListener(e -> pick(type));
			typeButtons.put(type, button);
			grid.add(button);
		});
		pick(type);

		addButton.setFocusable(false);
		addButton.addActionListener(e -> addSearched());
		JButton cancel = new JButton("Cancel");
		cancel.setFocusable(false);
		cancel.addActionListener(e ->
		{
			search.setText("");
			pick(HiscoreEndpoint.NORMAL);
		});
		JPanel buttons = new JPanel(new GridLayout(1, 2, 2, 0));
		buttons.setOpaque(false);
		buttons.add(addButton);
		buttons.add(cancel);

		JPanel card = new JPanel(new DynamicGridLayout(0, 1, 0, 4));
		card.setOpaque(false);
		card.add(addQuestion);
		card.add(grid);
		card.add(typeHint);
		card.add(buttons);
		return card;
	}

	/** The account type that the search bar adds a player with, lit on its button. */
	private void pick(HiscoreEndpoint type)
	{
		this.type = type;
		typeButtons.forEach((each, button) ->
		{
			boolean on = each == type;
			button.setBackground(on ? ColorScheme.BRAND_ORANGE : ColorScheme.DARKER_GRAY_HOVER_COLOR);
			button.setForeground(on ? ColorScheme.DARKER_GRAY_COLOR : Color.WHITE);
		});
		typeHint.setText(TYPE_HINTS.get(type));
	}

	/** The question that the remove button asks, in place of a dialog. */
	private JPanel removeConfirm()
	{
		JButton yes = new JButton("Yes");
		yes.addActionListener(e ->
		{
			removeRow.setVisible(false);
			tracker.remove(String.valueOf(picker.getSelectedItem()));
		});
		JButton no = new JButton("No");
		no.addActionListener(e ->
		{
			removeRow.setVisible(false);
			revalidate();
		});
		JPanel buttons = new JPanel(new GridLayout(1, 0, 2, 0));
		buttons.setOpaque(false);
		for (JButton button : new JButton[]{yes, no})
		{
			button.setFocusable(false);
			buttons.add(button);
		}
		// The question on its own line, so that a long name is not cut, and the buttons under it.
		JPanel confirm = new JPanel(new BorderLayout(0, 4));
		confirm.setOpaque(false);
		confirm.add(removeQuestion, BorderLayout.NORTH);
		confirm.add(buttons, BorderLayout.SOUTH);
		return confirm;
	}

	/** Switches between the Players tab and the Group tab. */
	private boolean tab(boolean group)
	{
		groupTab = group;
		for (JPanel row : new JPanel[]{searchRow, pickRow, subtitleRow})
		{
			row.setVisible(!group);
		}
		typeRow.setVisible(!group && !search.getText().trim().isEmpty());
		removeRow.setVisible(false);
		content.removeAll();
		content.add(group ? groupBody : body, BorderLayout.NORTH);
		back = 0;
		load();
		revalidate();
		repaint();
		return true;
	}

	/** The account types show while a name is typed, with the type of a tracked player picked. */
	private void typed()
	{
		error = null;
		search.setIcon(IconTextField.Icon.SEARCH);
		card();
		subtitle();
		revalidate();
	}

	/**
	 * The add card for the name in the search bar. When the name becomes a tracked player, its type
	 * is picked; when it stops being one, Normal is.
	 */
	private void card()
	{
		String name = search.getText().trim();
		// Hidden while the name shows an error, until it is typed again.
		typeRow.setVisible(!name.isEmpty() && !groupTab && error == null);
		String key = key(name);
		String tracked = key == null ? null
			: roster.keySet().stream().filter(each -> key.equals(key(each))).findFirst().orElse(null);
		if (!Objects.equals(tracked, typedTracked))
		{
			pick(tracked != null ? roster.get(tracked) : HiscoreEndpoint.NORMAL);
		}
		typedTracked = tracked;
		addQuestion.setText(tracked != null ? "Account type of " + tracked : "Add " + name + " as");
		addButton.setText(tracked != null ? "Save" : "Add");
	}

	/** The key of the name, or null when it is not a player name. */
	@Nullable
	private static String key(String name)
	{
		try
		{
			return name.isEmpty() ? null : SnapshotStore.fileName(name);
		}
		catch (IllegalArgumentException e)
		{
			return null;
		}
	}

	private void addSearched()
	{
		String name = search.getText().trim();
		if (name.isEmpty())
		{
			return;
		}
		try
		{
			// A tracked player keeps the name as the roster writes it, whatever its case in the search bar.
			add(typedTracked != null ? typedTracked : name, type);
			search.setText("");
			// The next name starts from Normal.
			pick(HiscoreEndpoint.NORMAL);
		}
		catch (IllegalArgumentException e)
		{
			error = "\"" + name + "\" is not a player name";
			search.setIcon(IconTextField.Icon.ERROR);
			typeRow.setVisible(false);
			subtitle();
		}
	}

	/** Sets the grey text that the text field inside the component shows while it is empty. */
	private static void placeholder(Component component, String text)
	{
		if (component instanceof JTextField)
		{
			((JTextField) component).putClientProperty("JTextField.placeholderText", text);
		}
		else if (component instanceof Container)
		{
			for (Component part : ((Container) component).getComponents())
			{
				placeholder(part, text);
			}
		}
	}

	/** The component with the gap above it, so that a hidden row of the header leaves no gap. */
	private static JPanel gap(JComponent component)
	{
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(new EmptyBorder(6, 0, 0, 0));
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.add(component, BorderLayout.CENTER);
		return row;
	}

	/** A title that folds what is under it, with the total XP gained on the right. */
	private static JPanel foldRow(JButton fold, JLabel total)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setOpaque(false);
		row.setBorder(new EmptyBorder(10, 4, 4, 4));
		row.add(fold, BorderLayout.CENTER);
		row.add(total, BorderLayout.EAST);
		return row;
	}

	private static JPanel section(String title, String detail, JPanel content)
	{
		JButton name = foldButton();
		name.setText("▾ " + title);
		name.addActionListener(e ->
		{
			content.setVisible(!content.isVisible());
			name.setText((content.isVisible() ? "▾ " : "▸ ") + title);
		});
		JLabel columns = small(ColorScheme.LIGHT_GRAY_COLOR);
		columns.setText(detail);
		JPanel head = new JPanel(new BorderLayout());
		head.setOpaque(false);
		head.setBorder(new EmptyBorder(12, 4, 4, 4));
		head.add(name, BorderLayout.WEST);
		head.add(columns, BorderLayout.EAST);

		JPanel section = new JPanel(new BorderLayout());
		section.setOpaque(false);
		section.add(head, BorderLayout.NORTH);
		section.add(content, BorderLayout.CENTER);
		return section;
	}

	private static JButton foldButton()
	{
		JButton button = new JButton();
		button.setHorizontalAlignment(SwingConstants.LEFT);
		button.setFont(FontManager.getRunescapeBoldFont());
		button.setForeground(Color.WHITE);
		button.setContentAreaFilled(false);
		button.setBorderPainted(false);
		button.setFocusable(false);
		button.setBorder(new EmptyBorder(0, 0, 0, 0));
		return button;
	}

	private static JPanel rows()
	{
		JPanel rows = new JPanel(new GridLayout(0, 1, 0, 1));
		rows.setOpaque(false);
		return rows;
	}

	/**
	 * A skill: its icon, level and name on one line, with the new level after an arrow when the
	 * period gained one. On the right, the XP gained in the period in green, over the total XP.
	 */
	private final class SkillRow extends JPanel
	{
		private final JLabel level = label(FontManager.getRunescapeFont(), Color.WHITE);
		private final JLabel levelUp = label(FontManager.getRunescapeFont(), GAIN);
		private final JLabel name = label(FontManager.getRunescapeFont(), Color.WHITE);
		private final JLabel gain = label(FontManager.getRunescapeFont(), GAIN);
		private final JLabel xp = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
		/** The gap between the icon, the line and the numbers, and between the level and the name. */
		private static final int GAP = 4;
		private final JLabel icon;
		private final JPanel line = new JPanel();
		/** The gain and the XP in full, and short for a row whose full numbers would leave too little room for the name. */
		private String fullGain = "";
		private String fullXp = "";
		private String shortGain = "";
		private String shortXp = "";

		SkillRow(HiscoreSkill skill)
		{
			super(new BorderLayout(GAP, 0));
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(3, 8, 3, 8));

			icon = icon(skill, BIG_ICON);
			add(icon, BorderLayout.WEST);

			FontMetrics metrics = level.getFontMetrics(level.getFont());
			Dimension twoDigits = new Dimension(metrics.stringWidth("99"), metrics.getHeight());
			level.setPreferredSize(twoDigits);
			level.setMinimumSize(twoDigits);
			level.setMaximumSize(twoDigits);
			levelUp.setIconTextGap(2);
			name.setText(skill.getName());
			// Only the name gives way when the numbers of a row are very large: it ends in an ellipsis.
			name.setMinimumSize(new Dimension(0, metrics.getHeight()));
			line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
			line.setOpaque(false);
			line.add(level);
			line.add(levelUp);
			line.add(Box.createHorizontalStrut(GAP));
			line.add(name);
			// The line is as tall as the row, and BoxLayout puts its labels in the middle of it.
			add(line, BorderLayout.CENTER);

			JPanel numbers = new JPanel(new GridLayout(2, 1));
			numbers.setOpaque(false);
			for (JLabel number : new JLabel[]{gain, xp})
			{
				number.setHorizontalAlignment(SwingConstants.RIGHT);
				numbers.add(number);
			}
			add(numbers, BorderLayout.EAST);
		}

		void show(PlayerView view, HiscoreSkill skill)
		{
			// The numbers at the end of the period: the newest for the period that holds today.
			Skill entry = view.getEnd().get(skill);
			Skill start = view.getStart() == null ? null : view.getStart().get(skill);
			level.setText(entry == null ? "–" : String.valueOf(start != null && start.getLevel() < entry.getLevel() ? start.getLevel() : entry.getLevel()));
			boolean up = entry != null && start != null && start.getLevel() < entry.getLevel();
			levelUp.setIcon(up ? LEVEL_UP : null);
			levelUp.setText(up ? String.valueOf(entry.getLevel()) : "");
			levelUp.setBorder(new EmptyBorder(0, up ? 4 : 0, 0, 0));
			fullXp = entry == null ? "–" : full(entry.getExperience()) + " xp";
			shortXp = entry == null ? "–" : brief(entry.getExperience()) + " xp";
			String plus = plus(view.getGains().get(skill), TrackerPanel::full);
			fullGain = plus.isEmpty() ? "" : plus + " xp";
			String shortPlus = plus(view.getGains().get(skill), TrackerPanel::brief);
			shortGain = shortPlus.isEmpty() ? "" : shortPlus + " xp";
			gain.setText(fullGain);
			xp.setText(fullXp);
			// The exact numbers, also for a row that shows them short.
			Skill now = view.getLatest().get(skill);
			Long gained = view.getGains().get(skill);
			String period = title(view).toLowerCase(Locale.ROOT);
			setToolTipText(entry == null ? "<html>" + skill.getName() + "<br>Not ranked</html>"
				: "<html>" + skill.getName() + "<br>Level " + entry.getLevel() + " · " + full(entry.getExperience()) + " XP"
				+ (now != null && now.getRank() > 0 ? "<br>Rank #" + full(now.getRank()) : "")
				+ "<br>" + (gained != null && gained > 0 ? "+" + full(gained) + " XP " + period : "No gain " + period) + "</html>");
		}

		/** The numbers are in full when they leave the level, the new level and the whole name room. */
		@Override
		public void doLayout()
		{
			Insets insets = getInsets();
			int room = getWidth() - insets.left - insets.right - icon.getPreferredSize().width - 2 * GAP - line.getPreferredSize().width;
			FontMetrics metrics = xp.getFontMetrics(xp.getFont());
			boolean fits = Math.max(metrics.stringWidth(fullGain), metrics.stringWidth(fullXp)) <= room;
			gain.setText(fits ? fullGain : shortGain);
			xp.setText(fits ? fullXp : shortXp);
			super.doLayout();
		}
	}

	/**
	 * A boss: its icon, then the kills in the middle of the cell, or the kills over the gain when the
	 * period has one. Every cell is as tall as two lines, so that the rows of the grid are even.
	 */
	private final class BossCell extends JPanel
	{
		private final HiscoreSkill boss;
		private final JPanel numbers = new JPanel();
		private final JLabel kills = small(Color.WHITE);
		private final JLabel gain = small(GAIN);

		BossCell(HiscoreSkill boss)
		{
			super(new BorderLayout(4, 0));
			this.boss = boss;
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(3, 4, 3, 4));
			add(icon(boss, BIG_ICON), BorderLayout.WEST);
			numbers.setOpaque(false);
			add(numbers, BorderLayout.CENTER);
			// The digits of the kills start where the digits of a gain start, after its plus sign.
			FontMetrics metrics = kills.getFontMetrics(kills.getFont());
			kills.setBorder(new EmptyBorder(0, metrics.stringWidth("+"), 0, 0));
			numbers.setPreferredSize(new Dimension(0, 2 * metrics.getHeight()));
		}

		void show(PlayerView view, HiscoreSkill skill)
		{
			Skill entry = view.getLatest().get(skill);
			Long gained = view.getGains().get(skill);
			score(kills, entry);
			gain.setText(plus(gained, TrackerPanel::brief));
			setToolTipText(tip(view, boss, "kills"));
			numbers.removeAll();
			numbers.setLayout(new GridLayout(gain.getText().isEmpty() ? 1 : 2, 1));
			numbers.add(kills);
			if (!gain.getText().isEmpty())
			{
				numbers.add(gain);
			}
		}
	}

	/** A clue tier or an activity: its icon, its name, then the score and the gain. */
	private final class ScoreRow extends JPanel
	{
		private final JLabel score = small(Color.WHITE);
		private final JLabel gain = small(GAIN);

		private final String unit;

		ScoreRow(HiscoreSkill activity)
		{
			super(new BorderLayout(6, 0));
			unit = PlayerView.isClue(activity) ? "completed" : "score";
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(4, 8, 4, 8));
			add(icon(activity), BorderLayout.WEST);
			JLabel name = new JLabel(name(activity));
			name.setForeground(Color.WHITE);
			add(name, BorderLayout.CENTER);
			JPanel numbers = line();
			numbers.add(score, BorderLayout.WEST);
			numbers.add(gain, BorderLayout.EAST);
			add(numbers, BorderLayout.EAST);
		}

		void show(PlayerView view, HiscoreSkill skill)
		{
			score(score, view.getLatest().get(skill));
			gain.setText(plus(view.getGains().get(skill), TrackerPanel::brief));
			setToolTipText(tip(view, skill, unit));
		}
	}

	/** The name, the rank, the total and the gain in the period of a boss, a clue tier or an activity. */
	private static String tip(PlayerView view, HiscoreSkill skill, String unit)
	{
		Skill entry = view.getLatest().get(skill);
		if (entry == null || entry.getLevel() <= 0)
		{
			return "<html>" + skill.getName() + "<br>Not ranked</html>";
		}
		Long gain = view.getGains().get(skill);
		String period = title(view).toLowerCase(Locale.ROOT);
		return "<html>" + skill.getName() + "<br>Rank #" + full(entry.getRank()) + "<br>" + full(entry.getLevel()) + " " + unit + "<br>"
			+ (gain != null && gain > 0 ? "+" + full(gain) + " " + period : "No gain " + period)
			+ "</html>";
	}

	/** What the gain of an entry counts: XP, kills, or the name of a clue tier or an activity. */
	private static String unit(HiscoreSkill skill)
	{
		return skill.getType() == HiscoreSkillType.SKILL ? "XP" : skill.getType() == HiscoreSkillType.BOSS ? "kills" : name(skill);
	}

	/** The kills or the score of an entry, which RuneLite keeps in the level, or a grey dash when it is not ranked. */
	private static void score(JLabel label, @Nullable Skill entry)
	{
		int value = entry == null ? 0 : Math.max(0, entry.getLevel());
		label.setText(value == 0 ? "–" : brief(value));
		label.setForeground(value == 0 ? ColorScheme.LIGHT_GRAY_COLOR : Color.WHITE);
	}

	private static String name(HiscoreSkill activity)
	{
		if (PlayerView.isClue(activity))
		{
			String tier = activity.name().substring("CLUE_SCROLL_".length());
			return tier.charAt(0) + tier.substring(1).toLowerCase(Locale.ROOT) + " clues";
		}
		return SHORT_NAMES.getOrDefault(activity, activity.getName());
	}

	private JLabel icon(HiscoreSkill skill)
	{
		return icon(skill, ICON);
	}

	private JLabel icon(HiscoreSkill skill, int size)
	{
		JLabel icon = new JLabel();
		icon.setPreferredSize(new Dimension(size, size));
		icons.show(skill, icon);
		return icon;
	}

	private static <T> T put(Map<HiscoreSkill, ? super T> map, HiscoreSkill skill, T component)
	{
		map.put(skill, component);
		return component;
	}

	private static JPanel line()
	{
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		return line;
	}

	private static JLabel small(Color color)
	{
		return label(FontManager.getRunescapeSmallFont(), color);
	}

	private static JLabel label(Font font, Color color)
	{
		JLabel label = new JLabel();
		label.setFont(font);
		label.setForeground(color);
		return label;
	}

	/**
	 * Lays out the cells of one number column. The column is as wide as its widest number. Each
	 * number starts at the same edge, and its sign, a {@code +}, a {@code -} or a {@code #}, hangs to the left.
	 */
	private static void column(List<JLabel> cells)
	{
		if (cells.isEmpty())
		{
			return;
		}
		FontMetrics metrics = cells.get(0).getFontMetrics(cells.get(0).getFont());
		int hang = 0;
		int width = 0;
		for (JLabel cell : cells)
		{
			String sign = sign(cell.getText());
			hang = Math.max(hang, metrics.stringWidth(sign));
			width = Math.max(width, metrics.stringWidth(cell.getText().substring(sign.length())));
		}
		for (JLabel cell : cells)
		{
			cell.setBorder(new EmptyBorder(0, hang - metrics.stringWidth(sign(cell.getText())), 0, 0));
			cell.setPreferredSize(new Dimension(hang + width, metrics.getHeight()));
		}
	}

	private static String sign(String text)
	{
		return text.startsWith("+") || text.startsWith("-") || text.startsWith("#") ? text.substring(0, 1) : "";
	}

	private static String plus(@Nullable Long gain, LongFunction<String> format)
	{
		return gain == null || gain <= 0 ? "" : signed(gain, format);
	}

	/** A change with its sign. A score such as that of Last Man Standing can go down. */
	private static String signed(long change, LongFunction<String> format)
	{
		return (change > 0 ? "+" : "-") + format.apply(Math.abs(change));
	}

	/** A number in at most five characters: the full figure below 10,000, then three digits and a unit. */
	static String brief(long number)
	{
		if (number < 10_000)
		{
			return full(number);
		}
		BigDecimal digits = new BigDecimal(number).round(new MathContext(3, RoundingMode.DOWN));
		int unit = number >= 1_000_000_000 ? 9 : number >= 1_000_000 ? 6 : 3;
		return digits.movePointLeft(unit).toPlainString() + " kMB".charAt(unit / 3);
	}

	private static String full(long number)
	{
		return String.format(Locale.ENGLISH, "%,d", number);
	}
}
