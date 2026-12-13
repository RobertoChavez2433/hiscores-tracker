package com.advancedxptracker;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GridLayout;
import java.awt.Insets;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.LongFunction;
import javax.annotation.Nullable;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * The side panel: the player picker, the period, a summary of what changed in it, then
 * the skills, bosses, clues and activities of the player. Each part collapses from its title.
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
	private static final int SKILL_ICON = 20;
	/** The most rows of the summary. The rest are counted on one more row. */
	private static final int SUMMARY_ROWS = 10;
	/** The room beside the icon of a boss, at the width that RuneLite promises a panel. */
	private static final int BOSS_ROOM = (PANEL_WIDTH - 2 * 4 - 2 * 2) / 3 - 2 * 4 - ICON - 4;
	private static final HiscoreEndpoint[] TYPES = {
		HiscoreEndpoint.NORMAL, HiscoreEndpoint.IRONMAN, HiscoreEndpoint.HARDCORE_IRONMAN, HiscoreEndpoint.ULTIMATE_IRONMAN
	};
	/** Names that are too long for a row. Clue names are made from the tier. */
	private static final Map<HiscoreSkill, String> SHORT_NAMES = new EnumMap<>(HiscoreSkill.class);

	static
	{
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

	private final JComboBox<String> picker = new JComboBox<>();
	private final JButton add = new JButton("+");
	private final JButton remove = new JButton("−");
	private final JButton refresh = new JButton("↻");
	private final JLabel subtitle = small(ColorScheme.LIGHT_GRAY_COLOR);
	private final Map<PlayerView.Span, JButton> periods = new EnumMap<>(PlayerView.Span.class);
	private final JButton previous = new JButton("‹");
	private final JButton next = new JButton("›");
	private final JLabel range = new JLabel("", SwingConstants.CENTER);
	private final JButton fold = foldButton();
	private final JLabel total = small(GAIN);
	private final JPanel summary = rows();
	private final JScrollPane scroll;
	private final Map<HiscoreSkill, SkillRow> skills = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, BossCell> bosses = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, ScoreRow> clues = new EnumMap<>(HiscoreSkill.class);
	private final Map<HiscoreSkill, ScoreRow> activities = new EnumMap<>(HiscoreSkill.class);

	/** The roster, by name, sorted for the picker. */
	private Map<String, HiscoreEndpoint> roster = Collections.emptyMap();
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
		add(header(), BorderLayout.NORTH);

		JPanel body = new JPanel(new DynamicGridLayout(0, 1));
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
		JPanel foldRow = new JPanel(new BorderLayout(6, 0));
		foldRow.setOpaque(false);
		foldRow.setBorder(new EmptyBorder(10, 4, 4, 4));
		foldRow.add(fold, BorderLayout.CENTER);
		foldRow.add(total, BorderLayout.EAST);
		body.add(foldRow);
		body.add(summary);
		body.add(section("Skills", "Level · XP · Rank", skillRows));
		body.add(section("Bosses", "Kills · gained", bossGrid));
		body.add(section("Clues", "Completed · gained", clueRows));
		body.add(section("Activities", "Score · gained", activityRows));

		JPanel top = new JPanel(new BorderLayout());
		top.add(body, BorderLayout.NORTH);
		scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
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
			Object selected = picker.getSelectedItem();
			if (selected != null && SnapshotStore.fileName(player).equals(SnapshotStore.fileName(selected.toString())))
			{
				load();
			}
		});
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
		added = name;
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
		scroll.setVisible(!roster.isEmpty());
		subtitle();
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

	void show(PlayerView view)
	{
		shown = view;
		subtitle();
		periods.forEach((period, button) ->
		{
			boolean on = period == view.getPeriod();
			button.setBackground(on ? ColorScheme.BRAND_ORANGE : ColorScheme.DARKER_GRAY_HOVER_COLOR);
			button.setForeground(on ? ColorScheme.DARKER_GRAY_COLOR : Color.WHITE);
		});
		range.setText(range(view));
		previous.setEnabled(view.isEarlier());
		next.setEnabled(view.getBack() > 0);
		summarize(view);

		List<JLabel> column = new ArrayList<>();
		skills.forEach((skill, row) ->
		{
			row.show(view.getLatest().get(skill), view.getGains().get(skill));
			column.add(row.rank);
			column.add(row.gain);
		});
		column(column);
		bosses.forEach((skill, cell) -> cell.show(view.getLatest().get(skill), view.getGains().get(skill)));
		for (Map<HiscoreSkill, ScoreRow> rows : Arrays.asList(clues, activities))
		{
			List<JLabel> scores = new ArrayList<>();
			List<JLabel> gains = new ArrayList<>();
			rows.forEach((skill, row) ->
			{
				row.show(view.getLatest().get(skill), view.getGains().get(skill));
				scores.add(row.score);
				gains.add(row.gain);
			});
			column(scores);
			column(gains);
		}
		revalidate();
		repaint();
	}

	/** The progress of a pass while it runs, else the account type and the total level of the player on screen. */
	private void subtitle()
	{
		if (checking != null)
		{
			subtitle.setText(checking);
		}
		else if (roster.isEmpty())
		{
			subtitle.setText("Add a player with +");
		}
		else if (shown == null)
		{
			subtitle.setText("");
		}
		else
		{
			Skill overall = shown.getLatest().get(HiscoreSkill.OVERALL);
			subtitle.setText(shown.getType().getName() + (overall == null ? "" : " · total " + full(overall.getLevel())));
		}
	}

	/** The title, the total XP gain and the rows of what changed in the period, unless the summary is folded. */
	private void summarize(PlayerView view)
	{
		String period = view.getPeriod().name().toLowerCase(Locale.ROOT);
		String title = view.getBack() > 0 ? "That " + period : view.getPeriod() == PlayerView.Span.DAY ? "Today" : "This " + period;
		boolean folded = config.summaryFolded();
		fold.setText((folded ? "▸ " : "▾ ") + title);
		String xp = plus(view.getGains().get(HiscoreSkill.OVERALL), TrackerPanel::brief);
		total.setText(xp.isEmpty() ? "No XP gained" : xp + " XP");
		total.setForeground(xp.isEmpty() ? ColorScheme.LIGHT_GRAY_COLOR : GAIN);

		summary.removeAll();
		if (folded)
		{
			return;
		}
		List<HiscoreSkill> changed = view.changed();
		if (changed.isEmpty())
		{
			JLabel none = small(ColorScheme.LIGHT_GRAY_COLOR);
			none.setText("No gains " + title.toLowerCase(Locale.ROOT));
			summary.add(row(none));
			return;
		}
		List<JLabel> gains = new ArrayList<>();
		for (HiscoreSkill skill : changed.subList(0, Math.min(SUMMARY_ROWS, changed.size())))
		{
			JLabel gain = small(GAIN);
			gains.add(gain);
			summary.add(change(view, skill, gain));
		}
		column(gains);
		if (changed.size() > SUMMARY_ROWS)
		{
			JLabel more = small(ColorScheme.LIGHT_GRAY_COLOR);
			more.setText("+ " + (changed.size() - SUMMARY_ROWS) + " more");
			summary.add(row(more));
		}
	}

	/**
	 * A row of the summary. A skill shows its exact XP gain and its level, with the new level when a
	 * level was gained. A boss shows the kills gained and the new total, and a clue tier or an
	 * activity the score gained, the new total and its name.
	 */
	private JPanel change(PlayerView view, HiscoreSkill skill, JLabel gain)
	{
		long value = view.getGains().get(skill);
		Skill end = view.getEnd().get(skill);
		JLabel detail = small(ColorScheme.LIGHT_GRAY_COLOR);
		JLabel levelUp = small(GAIN);
		if (skill.getType() == HiscoreSkillType.SKILL)
		{
			gain.setText("+" + full(value));
			Skill start = view.getStart() == null ? null : view.getStart().get(skill);
			int from = start == null ? end.getLevel() : start.getLevel();
			detail.setText("XP · lvl " + from);
			levelUp.setText(end.getLevel() > from ? "→ " + end.getLevel() : "");
		}
		else
		{
			gain.setText("+" + brief(value));
			detail.setText(brief(end.getLevel()) + " " + (skill.getType() == HiscoreSkillType.BOSS ? "kills" : name(skill)));
		}

		JPanel row = row(icon(skill));
		row.setToolTipText(skill.getName());
		JPanel text = line();
		text.add(detail, BorderLayout.WEST);
		text.add(levelUp, BorderLayout.CENTER);
		JPanel numbers = line();
		numbers.add(gain, BorderLayout.WEST);
		numbers.add(text, BorderLayout.CENTER);
		row.add(numbers, BorderLayout.CENTER);
		return row;
	}

	private static JPanel row(JLabel first)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(4, 8, 4, 8));
		row.add(first, BorderLayout.WEST);
		return row;
	}

	private static String range(PlayerView view)
	{
		LocalDate first = view.getFirst();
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

	private JPanel header()
	{
		JPanel header = new JPanel(new DynamicGridLayout(0, 1, 0, 6));
		header.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		header.setBorder(new EmptyBorder(8, 8, 8, 8));

		picker.setFocusable(false);
		picker.addActionListener(e ->
		{
			if (!filling)
			{
				picked();
			}
		});
		add.setToolTipText("Add a player");
		add.addActionListener(e -> askToAdd());
		remove.setToolTipText("Remove the player and its history");
		remove.setEnabled(false);
		remove.addActionListener(e -> askToRemove());
		refresh.setToolTipText("Look up every player again");
		refresh.addActionListener(e -> tracker.refreshAll());
		JPanel buttons = new JPanel(new GridLayout(1, 0, 2, 0));
		buttons.setOpaque(false);
		for (JButton button : new JButton[]{add, remove, refresh})
		{
			button.setFocusable(false);
			button.setMargin(new Insets(0, 0, 0, 0));
			button.setPreferredSize(new Dimension(24, 24));
			buttons.add(button);
		}
		JPanel top = new JPanel(new BorderLayout(4, 0));
		top.setOpaque(false);
		top.add(picker, BorderLayout.CENTER);
		top.add(buttons, BorderLayout.EAST);
		header.add(top);

		header.add(subtitle);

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
		header.add(periodButtons);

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
		header.add(nav);
		return header;
	}

	private void askToAdd()
	{
		JTextField name = new JTextField();
		JComboBox<HiscoreEndpoint> type = new JComboBox<>(TYPES);
		type.setRenderer(new DefaultListCellRenderer()
		{
			@Override
			public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focused)
			{
				return super.getListCellRendererComponent(list, ((HiscoreEndpoint) value).getName(), index, selected, focused);
			}
		});
		JPanel form = new JPanel(new GridLayout(0, 1, 0, 4));
		form.add(new JLabel("Name"));
		form.add(name);
		form.add(new JLabel("Account type"));
		form.add(type);
		if (JOptionPane.showConfirmDialog(this, form, "Add a player", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION
			|| name.getText().trim().isEmpty())
		{
			return;
		}
		try
		{
			add(name.getText().trim(), (HiscoreEndpoint) type.getSelectedItem());
		}
		catch (IllegalArgumentException e)
		{
			JOptionPane.showMessageDialog(this, "\"" + name.getText().trim() + "\" is not a player name.", "Add a player", JOptionPane.WARNING_MESSAGE);
		}
	}

	private void askToRemove()
	{
		Object name = picker.getSelectedItem();
		if (name != null && JOptionPane.showConfirmDialog(this, "Remove " + name + " and its history?", "Remove a player",
			JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION)
		{
			tracker.remove(name.toString());
		}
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

	private final class SkillRow extends JPanel
	{
		private final JLabel level = new JLabel();
		private final JLabel name = new JLabel();
		private final JLabel rank = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
		private final JLabel xp = label(FontManager.getRunescapeFont(), ColorScheme.LIGHT_GRAY_COLOR);
		private final JLabel gain = label(FontManager.getRunescapeFont(), GAIN);

		SkillRow(HiscoreSkill skill)
		{
			super(new BorderLayout(6, 0));
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(3, 8, 3, 8));

			add(icon(skill, SKILL_ICON), BorderLayout.WEST);

			level.setFont(FontManager.getRunescapeSmallFont());
			level.setForeground(Color.WHITE);
			FontMetrics metrics = level.getFontMetrics(level.getFont());
			level.setPreferredSize(new Dimension(metrics.stringWidth("99"), metrics.getHeight()));
			name.setForeground(Color.WHITE);
			name.setText(skill.getName());

			JPanel top = line();
			JPanel left = new JPanel(new BorderLayout(6, 0));
			left.setOpaque(false);
			left.add(level, BorderLayout.WEST);
			left.add(name, BorderLayout.CENTER);
			top.add(left, BorderLayout.CENTER);
			top.add(rank, BorderLayout.EAST);
			JPanel bottom = line();
			bottom.add(xp, BorderLayout.CENTER);
			bottom.add(gain, BorderLayout.EAST);

			JPanel lines = new JPanel(new GridLayout(2, 1));
			lines.setOpaque(false);
			lines.add(top);
			lines.add(bottom);
			add(lines, BorderLayout.CENTER);
		}

		void show(@Nullable Skill entry, @Nullable Long gain)
		{
			level.setText(entry == null ? "–" : String.valueOf(entry.getLevel()));
			xp.setText(entry == null ? "–" : full(entry.getExperience()));
			rank.setText(entry == null || entry.getRank() <= 0 ? "" : "#" + full(entry.getRank()));
			this.gain.setText(plus(gain, TrackerPanel::full));
		}
	}

	/** A boss: its icon, then the kills and the gain, on one row when both fit and stacked when not. */
	private final class BossCell extends JPanel
	{
		private final JPanel numbers = new JPanel();
		private final JLabel kills = small(Color.WHITE);
		private final JLabel gain = small(GAIN);

		BossCell(HiscoreSkill boss)
		{
			super(new BorderLayout(4, 0));
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(3, 4, 3, 4));
			setToolTipText(boss.getName());
			add(icon(boss), BorderLayout.WEST);
			numbers.setOpaque(false);
			add(numbers, BorderLayout.CENTER);
		}

		void show(@Nullable Skill entry, @Nullable Long gain)
		{
			score(kills, entry);
			this.gain.setText(plus(gain, TrackerPanel::brief));

			FontMetrics metrics = kills.getFontMetrics(kills.getFont());
			boolean oneRow = metrics.stringWidth(kills.getText()) + 4 + metrics.stringWidth(this.gain.getText()) <= BOSS_ROOM;
			numbers.removeAll();
			if (oneRow)
			{
				kills.setBorder(null);
				numbers.setLayout(new BorderLayout(4, 0));
				numbers.add(kills, BorderLayout.WEST);
				numbers.add(this.gain, BorderLayout.CENTER);
			}
			else
			{
				// The plus sign of the gain hangs to the left of the kills.
				kills.setBorder(new EmptyBorder(0, metrics.stringWidth("+"), 0, 0));
				numbers.setLayout(new GridLayout(2, 1));
				numbers.add(kills);
				numbers.add(this.gain);
			}
		}
	}

	/** A clue tier or an activity: its icon, its name, then the score and the gain. */
	private final class ScoreRow extends JPanel
	{
		private final JLabel score = small(Color.WHITE);
		private final JLabel gain = small(GAIN);

		ScoreRow(HiscoreSkill activity)
		{
			super(new BorderLayout(6, 0));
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

		void show(@Nullable Skill entry, @Nullable Long gain)
		{
			score(score, entry);
			this.gain.setText(plus(gain, TrackerPanel::brief));
		}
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
	 * number starts at the same edge, and its sign, a {@code +} or a {@code #}, hangs to the left.
	 */
	private static void column(List<JLabel> cells)
	{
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
		return text.startsWith("+") || text.startsWith("#") ? text.substring(0, 1) : "";
	}

	private static String plus(@Nullable Long gain, LongFunction<String> format)
	{
		return gain == null || gain <= 0 ? "" : "+" + format.apply(gain);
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
