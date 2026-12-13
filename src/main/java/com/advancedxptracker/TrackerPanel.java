package com.advancedxptracker;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.GridLayout;
import java.awt.Insets;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import javax.annotation.Nullable;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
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
 * The side panel: the player picker, the period, then the skills of the player in that period.
 *
 * <p>The panel holds no data of its own. It builds a {@link PlayerView} off the client thread for
 * the player and the period on screen, and paints it. The rows are made once and only their text
 * changes.</p>
 *
 * <p>Each number column is as wide as its widest value on screen and sits against the right edge.
 * Its numbers start at the same left edge, on the first digit, and a sign hangs to the left.</p>
 */
@Slf4j
class TrackerPanel extends PluginPanel
{
	/** Puts the sprite of an entry on a label, now or later on the client thread. */
	interface Icons
	{
		void show(HiscoreSkill skill, JLabel label);
	}

	private static final Color GAIN = ColorScheme.GRAND_EXCHANGE_PRICE;
	private static final int ICON = 16;
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
	private static final DateTimeFormatter DAY_OF_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	private final SnapshotStore store;
	private final Executor executor;
	private final Clock clock;
	private final Icons icons;

	private final JComboBox<String> picker = new JComboBox<>();
	private final JLabel subtitle = small(ColorScheme.LIGHT_GRAY_COLOR);
	private final Map<PlayerView.Span, JButton> periods = new EnumMap<>(PlayerView.Span.class);
	private final JButton previous = new JButton("‹");
	private final JButton next = new JButton("›");
	private final JLabel range = new JLabel("", SwingConstants.CENTER);
	private final Map<HiscoreSkill, SkillRow> skills = new EnumMap<>(HiscoreSkill.class);

	/** The roster, by name, sorted for the picker. */
	private Map<String, HiscoreEndpoint> roster = Collections.emptyMap();
	private PlayerView.Span period = PlayerView.Span.DAY;
	private int back;
	/** The picker is being refilled, so its changes of selection are not the user's. */
	private boolean filling;

	TrackerPanel(SnapshotStore store, Executor executor, Clock clock, Icons icons)
	{
		super(false);
		this.store = store;
		this.executor = executor;
		this.clock = clock;
		this.icons = icons;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		add(header(), BorderLayout.NORTH);

		JPanel body = new JPanel(new DynamicGridLayout(0, 1));
		body.setBackground(ColorScheme.DARK_GRAY_COLOR);
		body.setBorder(new EmptyBorder(0, 4, 12, 4));
		body.add(section("Skills", "Level · XP · Rank"));
		JPanel rows = rows();
		for (HiscoreSkill skill : HiscoreSkill.values())
		{
			if (skill.getType() == HiscoreSkillType.SKILL)
			{
				SkillRow row = new SkillRow(skill);
				skills.put(skill, row);
				rows.add(row);
			}
		}
		body.add(rows);

		JPanel top = new JPanel(new BorderLayout());
		top.add(body, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		add(scroll, BorderLayout.CENTER);
	}

	void players(Map<String, HiscoreEndpoint> players)
	{
		Object selected = picker.getSelectedItem();
		roster = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		roster.putAll(players);
		filling = true;
		picker.removeAllItems();
		roster.keySet().forEach(picker::addItem);
		if (selected != null)
		{
			picker.setSelectedItem(selected);
		}
		filling = false;
		if (!Objects.equals(selected, picker.getSelectedItem()))
		{
			picked();
		}
	}

	private void picked()
	{
		back = 0;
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
		Skill overall = view.getLatest().get(HiscoreSkill.OVERALL);
		subtitle.setText(view.getType().getName() + (overall == null ? "" : " · total " + full(overall.getLevel())));
		periods.forEach((period, button) ->
		{
			boolean on = period == view.getPeriod();
			button.setBackground(on ? ColorScheme.BRAND_ORANGE : ColorScheme.DARKER_GRAY_HOVER_COLOR);
			button.setForeground(on ? ColorScheme.DARKER_GRAY_COLOR : Color.WHITE);
		});
		range.setText(range(view));
		previous.setEnabled(view.isEarlier());
		next.setEnabled(view.getBack() > 0);

		List<JLabel> column = new ArrayList<>();
		skills.forEach((skill, row) ->
		{
			row.show(view.getLatest().get(skill), view.getGains().get(skill));
			column.add(row.rank);
			column.add(row.gain);
		});
		column(column);
		revalidate();
		repaint();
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
		header.add(picker);

		header.add(subtitle);

		JPanel buttons = new JPanel(new GridLayout(1, 0, 2, 0));
		buttons.setOpaque(false);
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
			buttons.add(button);
		}
		header.add(buttons);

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

	private static JPanel section(String title, String detail)
	{
		JPanel section = new JPanel(new BorderLayout());
		section.setOpaque(false);
		section.setBorder(new EmptyBorder(12, 4, 4, 4));
		JLabel name = new JLabel(title);
		name.setFont(FontManager.getRunescapeBoldFont());
		name.setForeground(Color.WHITE);
		JLabel columns = small(ColorScheme.LIGHT_GRAY_COLOR);
		columns.setText(detail);
		section.add(name, BorderLayout.WEST);
		section.add(columns, BorderLayout.EAST);
		return section;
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
		private final JLabel rank = small(ColorScheme.LIGHT_GRAY_COLOR);
		private final JLabel xp = small(ColorScheme.LIGHT_GRAY_COLOR);
		private final JLabel gain = small(GAIN);

		SkillRow(HiscoreSkill skill)
		{
			super(new BorderLayout(6, 0));
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
			setBorder(new EmptyBorder(3, 8, 3, 8));

			JLabel icon = new JLabel();
			icon.setPreferredSize(new Dimension(ICON, ICON));
			icons.show(skill, icon);
			add(icon, BorderLayout.WEST);

			level.setFont(FontManager.getRunescapeBoldFont());
			level.setForeground(Color.WHITE);
			FontMetrics bold = level.getFontMetrics(level.getFont());
			level.setPreferredSize(new Dimension(bold.stringWidth("99"), bold.getHeight()));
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
			this.gain.setText(gain == null || gain <= 0 ? "" : "+" + full(gain));
		}
	}

	private static JPanel line()
	{
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		return line;
	}

	private static JLabel small(Color color)
	{
		JLabel label = new JLabel();
		label.setFont(FontManager.getRunescapeSmallFont());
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
		int hang = Math.max(metrics.stringWidth("+"), metrics.stringWidth("#"));
		int width = 0;
		for (JLabel cell : cells)
		{
			width = Math.max(width, metrics.stringWidth(digits(cell.getText())));
		}
		for (JLabel cell : cells)
		{
			String text = cell.getText();
			int sign = metrics.stringWidth(text.substring(0, text.length() - digits(text).length()));
			cell.setBorder(new EmptyBorder(0, hang - sign, 0, 0));
			cell.setPreferredSize(new Dimension(hang + width, metrics.getHeight()));
		}
	}

	private static String digits(String text)
	{
		return text.startsWith("+") || text.startsWith("#") ? text.substring(1) : text;
	}

	private static String full(long number)
	{
		return String.format(Locale.ENGLISH, "%,d", number);
	}
}
