package com.advancedxptracker;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.AbstractButton;
import javax.swing.CellRendererPane;
import javax.swing.ImageIcon;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.laf.RuneLiteLAF;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Paints the panel with the look and fonts of RuneLite in three states: a sample week, no gain,
 * and the widest value that each place can hold.
 */
public class TrackerPanelTest
{
	private static final int WIDTH = PluginPanel.PANEL_WIDTH + PluginPanel.SCROLLBAR_WIDTH;
	private static final LocalDate TODAY = LocalDate.parse("2026-12-12");
	private static final TrackerPanel.Icons GREY_SQUARES = (skill, label) ->
		label.setIcon(new ImageIcon(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)));

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final MovableClock clock = new MovableClock("2026-12-12T10:00:00Z");

	private enum State
	{
		SAMPLE, NO_GAIN, RECORD
	}

	@BeforeClass
	public static void lookAndFeel()
	{
		RuneLiteLAF.setup();
	}

	@Test
	public void noTextIsCutOffInAnyState() throws Exception
	{
		for (State state : State.values())
		{
			TrackerPanel panel = panel();
			panel.show(view(state));
			paint(panel);

			assertEquals(state.name(), Collections.emptyList(), cutOff(panel));
		}
	}

	@Test
	public void eachSkillShowsItsLevelNameRankExactXpAndGain() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		List<String> texts = texts(panel);

		assertSequence(texts, "98", "Ranged", "#43,676", "12,632,910", "+722,400", "90", "Prayer");
		assertSequence(texts, "Attack", "#12,000", "13,401,234", "99", "Defence");
		assertTrue(texts.contains("Ironman · total 2,104"));
	}

	@Test
	public void theNumbersOfTheColumnStartOnOneEdgeAndTheWidestEndsAtTheRightEdge() throws Exception
	{
		for (State state : new State[]{State.SAMPLE, State.RECORD})
		{
			TrackerPanel panel = panel();
			panel.show(view(state));
			paint(panel);

			Set<Integer> starts = new HashSet<>();
			int end = 0;
			int right = 0;
			for (JLabel cell : labels(panel))
			{
				String text = cell.getText();
				if (text.startsWith("#") || text.startsWith("+"))
				{
					FontMetrics metrics = cell.getFontMetrics(cell.getFont());
					int start = SwingUtilities.convertPoint(cell, cell.getInsets().left + metrics.stringWidth(text.substring(0, 1)), 0, panel).x;
					starts.add(start);
					end = Math.max(end, start + metrics.stringWidth(text.substring(1)));
					right = SwingUtilities.convertPoint(cell, cell.getWidth(), 0, panel).x;
				}
			}
			assertEquals(state.name(), 1, starts.size());
			assertEquals(state.name(), right, end);
		}
	}

	@Test
	public void thePeriodButtonsAndTheArrowsShowThatPeriod() throws Exception
	{
		SnapshotStore store = new SnapshotStore(folder.getRoot(), new Gson(), clock);
		clock.set("2026-11-01T12:00:00Z");
		store.record("Tin Whistle", snapshot(10_000));
		clock.set("2026-12-12T10:00:00Z");
		store.record("Tin Whistle", snapshot(15_000));
		TrackerPanel panel = new TrackerPanel(store, Runnable::run, clock, GREY_SQUARES);

		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		settle();
		assertEquals("Today", range(panel));
		assertTrue(texts(panel).contains("+5,000"));

		click(panel, "Week");
		assertEquals("6 – 12 Dec", range(panel));
		assertFalse(button(panel, "›").isEnabled());

		click(panel, "‹");
		assertEquals("29 Nov – 5 Dec", range(panel));
		assertTrue(button(panel, "›").isEnabled());
		assertFalse("no gain in that week", texts(panel).contains("+5,000"));

		click(panel, "Month");
		assertEquals("13 Nov – 12 Dec", range(panel));
		click(panel, "Year");
		assertEquals("13 Dec 2025 – 12 Dec 2026", range(panel));
	}

	@Test
	public void aChangeOfTheRosterKeepsThePeriodOnScreen() throws Exception
	{
		SnapshotStore store = new SnapshotStore(folder.getRoot(), new Gson(), clock);
		clock.set("2026-11-01T12:00:00Z");
		store.record("Tin Whistle", snapshot(10_000));
		clock.set("2026-12-12T10:00:00Z");
		TrackerPanel panel = new TrackerPanel(store, Runnable::run, clock, GREY_SQUARES);
		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		settle();
		click(panel, "Week");
		click(panel, "‹");

		Map<String, HiscoreEndpoint> both = new HashMap<>();
		both.put("Tin Whistle", HiscoreEndpoint.IRONMAN);
		both.put("Adam", HiscoreEndpoint.NORMAL);
		panel.players(both);
		settle();

		assertEquals("Tin Whistle", picker(panel).getSelectedItem());
		assertEquals("29 Nov – 5 Dec", range(panel));
	}

	@Test
	public void aViewThatTheUserMovedAwayFromIsNotShown() throws Exception
	{
		List<Runnable> held = new ArrayList<>();
		TrackerPanel panel = new TrackerPanel(new SnapshotStore(folder.getRoot(), new Gson(), clock), held::add, clock, GREY_SQUARES);
		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		held.clear();
		button(panel, "Week").doClick();
		button(panel, "Day").doClick();

		// The view of the week is built last, as when its read of the disk is slow.
		Collections.reverse(held);
		held.forEach(Runnable::run);
		settle();

		assertEquals("Today", range(panel));
	}

	/** A panel with the player of the canvas in its picker, and no history. */
	private TrackerPanel panel() throws InterruptedException, InvocationTargetException
	{
		TrackerPanel panel = new TrackerPanel(new SnapshotStore(folder.getRoot(), new Gson(), clock), Runnable::run, clock, GREY_SQUARES);
		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		settle();
		return panel;
	}

	/** A player of total level 2,104 who gained five skills in the sample week. */
	private static PlayerView view(State state)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		Map<HiscoreSkill, Long> gains = new EnumMap<>(HiscoreSkill.class);
		if (state == State.RECORD)
		{
			for (HiscoreSkill skill : HiscoreSkill.values())
			{
				if (skill.getType() == HiscoreSkillType.SKILL)
				{
					entries.put(skill, skill(1_999_999, 200_000_000));
					gains.put(skill, 200_000_000L);
				}
			}
			entries.put(HiscoreSkill.OVERALL, new Skill(1, 2_376, 4_800_000_000L));
		}
		else
		{
			int i = 0;
			for (HiscoreSkill skill : HiscoreSkill.values())
			{
				i++;
				if (skill.getType() == HiscoreSkillType.SKILL)
				{
					entries.put(skill, skill(30_000 + i * 2_311, 2_000_000 + i * 371_293L));
				}
			}
			entries.put(HiscoreSkill.OVERALL, new Skill(45_000, 2_104, 230_000_000L));
			entries.put(HiscoreSkill.ATTACK, skill(12_000, 13_401_234));
			entries.put(HiscoreSkill.DEFENCE, skill(19_919, 13_109_153));
			entries.put(HiscoreSkill.HITPOINTS, skill(35_757, 21_624_991));
			entries.put(HiscoreSkill.RANGED, skill(43_676, 12_632_910));
			entries.put(HiscoreSkill.PRAYER, skill(51_595, 5_440_829));
			entries.put(HiscoreSkill.HERBLORE, skill(40_785, 7_320_020));
			entries.put(HiscoreSkill.SLAYER, skill(64_542, 8_943_777));
			entries.put(HiscoreSkill.FARMING, skill(72_461, 14_051_696));
		}
		if (state == State.SAMPLE)
		{
			gains.put(HiscoreSkill.RANGED, 722_400L);
			gains.put(HiscoreSkill.HITPOINTS, 240_800L);
			gains.put(HiscoreSkill.SLAYER, 188_300L);
			gains.put(HiscoreSkill.HERBLORE, 91_600L);
			gains.put(HiscoreSkill.FARMING, 41_200L);
		}
		return new PlayerView("Tin Whistle", HiscoreEndpoint.IRONMAN, PlayerView.Span.WEEK, 0, TODAY.minusDays(6), TODAY, new Snapshot(entries), gains, true);
	}

	private static Skill skill(int rank, long xp)
	{
		return new Skill(rank, Math.min(99, Experience.getLevelForXp((int) xp)), xp);
	}

	private static Snapshot snapshot(long attackXp)
	{
		return new Snapshot(Collections.singletonMap(HiscoreSkill.ATTACK, skill(1000, attackXp)));
	}

	/** Lays the panel out at the width of the side panel and tall enough for all of it, then paints it. */
	private static void paint(TrackerPanel panel)
	{
		panel.setSize(WIDTH, panel.getPreferredSize().height);
		layout(panel);
		Graphics2D graphics = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB).createGraphics();
		panel.printAll(graphics);
		graphics.dispose();
	}

	private static void layout(Component component)
	{
		if (component instanceof Container)
		{
			((Container) component).doLayout();
			for (Component child : ((Container) component).getComponents())
			{
				layout(child);
			}
		}
	}

	/** Each text that is wider than the place that it has. */
	private static List<String> cutOff(TrackerPanel panel)
	{
		List<String> cut = new ArrayList<>();
		for (Component component : all(panel))
		{
			String text = component instanceof JLabel ? ((JLabel) component).getText()
				: component instanceof AbstractButton ? ((AbstractButton) component).getText() : null;
			if (text != null && !text.isEmpty() && !(component.getParent() instanceof CellRendererPane))
			{
				Insets insets = ((Container) component).getInsets();
				int width = component.getFontMetrics(component.getFont()).stringWidth(text) + insets.left + insets.right;
				if (width > component.getWidth())
				{
					cut.add(text + " needs " + width + " px and has " + component.getWidth());
				}
			}
		}
		return cut;
	}

	private static List<Component> all(Component component)
	{
		List<Component> all = new ArrayList<>();
		all.add(component);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				all.addAll(all(child));
			}
		}
		return all;
	}

	private static List<JLabel> labels(TrackerPanel panel)
	{
		return all(panel).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast).collect(Collectors.toList());
	}

	/** The texts of the labels, in the order of the panel. */
	private static List<String> texts(TrackerPanel panel)
	{
		return labels(panel).stream().map(JLabel::getText).filter(text -> !text.isEmpty()).collect(Collectors.toList());
	}

	private static void assertSequence(List<String> texts, String... sequence)
	{
		assertTrue(texts + " holds " + Arrays.toString(sequence), Collections.indexOfSubList(texts, Arrays.asList(sequence)) >= 0);
	}

	private static String range(TrackerPanel panel)
	{
		return texts(panel).stream().filter(text -> text.equals("Today") || text.contains(" – ")).findFirst().orElse(null);
	}

	@SuppressWarnings("unchecked")
	private static JComboBox<String> picker(TrackerPanel panel)
	{
		return (JComboBox<String>) all(panel).stream().filter(JComboBox.class::isInstance).findFirst().orElseThrow();
	}

	private static AbstractButton button(TrackerPanel panel, String text)
	{
		return all(panel).stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
			.filter(button -> text.equals(button.getText())).findFirst().orElseThrow(() -> new AssertionError("no button " + text));
	}

	private static void click(TrackerPanel panel, String text) throws InterruptedException, InvocationTargetException
	{
		button(panel, text).doClick();
		settle();
	}

	/** Waits for the views that the panel handed to the client thread. */
	private static void settle() throws InterruptedException, InvocationTargetException
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
