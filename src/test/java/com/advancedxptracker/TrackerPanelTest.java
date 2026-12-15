package com.advancedxptracker;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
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
import java.util.concurrent.Executor;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import javax.swing.AbstractButton;
import javax.swing.CellRendererPane;
import javax.swing.ImageIcon;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import net.runelite.api.Experience;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.IconTextField;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.ui.laf.RuneLiteLAF;
import net.runelite.client.util.Filepath;
import org.junit.Before;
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
	private final ManualScheduler scheduler = new ManualScheduler();
	private final Hiscores hiscores = new Hiscores(scheduler);
	private final Settings settings = new Settings();
	private SnapshotStore store;
	private Tracker tracker;
	private boolean groupSetting;
	private final AdvancedXpTrackerConfig config = new AdvancedXpTrackerConfig()
	{
		private boolean folded;

		@Override
		public boolean trackGroupIronman()
		{
			return groupSetting;
		}

		@Override
		public boolean summaryFolded()
		{
			return folded;
		}

		@Override
		public void summaryFolded(boolean folded)
		{
			this.folded = folded;
		}
	};

	private enum State
	{
		SAMPLE, NO_GAIN, RECORD
	}

	@BeforeClass
	public static void lookAndFeel()
	{
		RuneLiteLAF.setup();
	}

	@Before
	public void setUp()
	{
		store = new SnapshotStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), new Gson(), clock);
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

		assertSequence(texts, "98", "Ranged", "#43,676", "12,632,910 xp", "+722,400 xp", "90", "Prayer");
		assertSequence(texts, "Attack", "#12,000", "13,401,234 xp", "99", "Defence");
		assertTrue(texts.contains("Total 2,104 · 230M XP · #45,000"));
	}

	@Test
	public void theNumbersOfEachColumnStartOnOneEdgeAndTheWidestEndsAtTheRightOfTheColumn() throws Exception
	{
		for (State state : new State[]{State.SAMPLE, State.RECORD})
		{
			TrackerPanel panel = panel();
			panel.show(view(state));
			paint(panel);

			assertColumn(state + " summary", panel, filter(between(panel, "6 – 12 Dec", "▾ Skills"), "\\+[0-9.,kMB]+"));
			List<JLabel> skills = between(panel, "▾ Skills", "▾ Bosses");
			assertColumn(state + " skills", panel, filter(skills, "[#+].*"));
			for (String[] section : new String[][]{{"▾ Clues", "▾ Activities"}, {"▾ Activities", null}})
			{
				List<JLabel> rows = between(panel, section[0], section[1]);
				assertColumn(state + " " + section[0] + " scores", panel, filter(rows, "[0-9–][0-9.,]*[kMB]?"));
				assertColumn(state + " " + section[0] + " gains", panel, filter(rows, "\\+.*"));
			}
		}
	}

	@Test
	public void aBossShowsItsKillsInTheMiddleAndItsGainUnderThemWhenItHasOne() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		paint(panel);

		List<JLabel> grid = between(panel, "▾ Bosses", "▾ Clues");
		JLabel kills = label(grid, "212");
		JLabel gain = label(grid, "+3");
		assertTrue("the gain is under the kills", y(panel, gain) > y(panel, kills));
		assertEquals("the digits start on one edge", x(panel, kills) + kills.getInsets().left,
			x(panel, gain) + gain.getFontMetrics(gain.getFont()).stringWidth("+"));

		JLabel dash = label(grid, "–");
		Component cell = dash.getParent().getParent();
		assertEquals("every cell is as tall", kills.getParent().getParent().getHeight(), cell.getHeight());
		assertEquals("kills with no gain sit in the middle", cell.getHeight() / 2,
			y(panel, dash) - y(panel, cell) + dash.getHeight() / 2, 1);
	}

	@Test
	public void aBossAClueTierAndAnActivityTellTheirRankTotalAndGainInATooltip() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));

		Set<String> tips = all(panel).stream().filter(JComponent.class::isInstance).map(component -> ((JComponent) component).getToolTipText())
			.filter(tip -> tip != null).collect(Collectors.toSet());
		assertTrue(tips.toString(), tips.contains("<html>Barrows Chests<br>Rank #1,000<br>212 kills<br>+3 this week</html>"));
		assertTrue(tips.contains("<html>Clue Scrolls (elite)<br>Rank #1,000<br>57 completed<br>+2 this week</html>"));
		assertTrue(tips.contains("<html>LMS - Rank<br>Rank #1,000<br>512 score<br>No gain this week</html>"));
		assertTrue(tips.contains("<html>Clue Scrolls (master)<br>Not ranked</html>"));
	}

	@Test
	public void eachClueTierAndActivityShowsItsShortNameScoreAndGain() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		List<String> texts = texts(panel);

		assertSequence(texts, "Elite clues", "57", "+2", "Master clues", "–");
		assertSequence(texts, "LMS", "512", "PvP Arena", "–", "SW zeal", "1,150");
		assertSequence(texts, "Colosseum Glory", "8,400", "Coll. log", "604", "+5");
	}

	@Test
	public void theSummaryListsWhatChangedInThePeriodFirst() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		List<String> texts = texts(panel);

		assertSequence(texts, "+1.28M XP", "+722,400", "XP · lvl 98", "+240,800", "XP · lvl 99", "+188,300", "XP · lvl 94", "95");
		assertSequence(texts, "+41,200", "XP · lvl 99", "+1,450", "104k kills", "+140", "1,260 kills", "+3", "212 kills");
		assertSequence(texts, "+2", "318 All clues", "+2", "57 Elite clues", "+5", "604 Coll. log", "▾ Skills");

		panel.show(view(State.NO_GAIN));
		assertSequence(texts(panel), "No XP gained", "No gains this week", "▾ Skills");
	}

	@Test
	public void theSummaryShowsEveryRow() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.RECORD));
		List<String> texts = texts(panel);
		List<String> summary = texts.subList(texts.indexOf("+4.80B XP") + 1, texts.indexOf("▾ Skills"));

		long skills = Arrays.stream(HiscoreSkill.values()).filter(skill -> skill.getType() == HiscoreSkillType.SKILL).count();
		assertEquals(summary.toString(), skills, summary.stream().filter("+200,000,000"::equals).count());
		assertEquals(summary.toString(), HiscoreSkill.values().length - 1 - skills, summary.stream().filter("+99.9k"::equals).count());
		assertFalse(summary.toString(), summary.stream().anyMatch(text -> text.endsWith(" more")));
	}

	@Test
	public void theSummaryFoldsAndStaysFolded() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		button(panel, "▾ This week").doClick();

		assertTrue(config.summaryFolded());
		assertSequence(texts(panel), "+1.28M XP", "▾ Skills");

		TrackerPanel again = panel();
		again.show(view(State.SAMPLE));
		assertSequence(texts(again), "+1.28M XP", "▾ Skills");
		button(again, "▸ This week").doClick();
		assertSequence(texts(again), "+1.28M XP", "+722,400");
	}

	@Test
	public void eachSectionCollapsesFromItsTitle() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));

		button(panel, "▾ Skills").doClick();
		button(panel, "▾ Activities").doClick();
		assertSequence(texts(panel), "▸ Skills", "Level · XP · Rank", "▾ Bosses");
		assertSequence(texts(panel), "▸ Activities", "Score · gained");
		assertFalse(texts(panel).contains("LMS"));

		button(panel, "▸ Skills").doClick();
		assertSequence(texts(panel), "▾ Skills", "Level · XP · Rank", "99", "Attack");
	}

	@Test
	public void aShortNumberHasAtMostFiveCharacters()
	{
		assertEquals("9,999", TrackerPanel.brief(9_999));
		assertEquals("10.0k", TrackerPanel.brief(10_000));
		assertEquals("12.3k", TrackerPanel.brief(12_345));
		assertEquals("999k", TrackerPanel.brief(999_999));
		assertEquals("1.23M", TrackerPanel.brief(1_234_567));
		assertEquals("200M", TrackerPanel.brief(200_000_000));
		assertEquals("4.80B", TrackerPanel.brief(4_800_000_000L));
	}

	@Test
	public void thePeriodButtonsAndTheArrowsShowThatPeriod() throws Exception
	{
		clock.set("2026-11-01T12:00:00Z");
		store.record("Tin Whistle", snapshot(10_000));
		clock.set("2026-12-12T10:00:00Z");
		store.record("Tin Whistle", snapshot(15_000));
		TrackerPanel panel = panel(Runnable::run);

		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		settle();
		assertEquals("Today", range(panel));
		assertTrue(texts(panel).contains("+5,000"));
		assertTrue(texts(panel).contains("▾ Today"));

		click(panel, "Week");
		assertEquals("week from Monday", "7 – 12 Dec", range(panel));
		assertFalse(button(panel, "›").isEnabled());

		click(panel, "‹");
		assertEquals("30 Nov – 6 Dec", range(panel));
		assertTrue(texts(panel).contains("▾ That week"));
		assertTrue(button(panel, "›").isEnabled());
		assertFalse("no gain in that week", texts(panel).contains("+5,000"));

		click(panel, "Month");
		assertEquals("1 – 12 Dec", range(panel));
		click(panel, "‹");
		assertEquals("November, from the start on the 1st", "1 – 30 Nov", range(panel));
		assertFalse("no month before the start", button(panel, "‹").isEnabled());
		click(panel, "Year");
		assertEquals("the year from the start", "1 Nov – 12 Dec", range(panel));
		assertTrue(texts(panel).contains("+5,000 XP"));
		assertFalse(button(panel, "‹").isEnabled());
	}

	@Test
	public void aChangeOfTheRosterKeepsThePeriodOnScreen() throws Exception
	{
		clock.set("2026-11-01T12:00:00Z");
		store.record("Tin Whistle", snapshot(10_000));
		clock.set("2026-12-12T10:00:00Z");
		TrackerPanel panel = panel(Runnable::run);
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
		assertEquals("30 Nov – 6 Dec", range(panel));
	}

	@Test
	public void aViewThatTheUserMovedAwayFromIsNotShown() throws Exception
	{
		List<Runnable> held = new ArrayList<>();
		TrackerPanel panel = panel(held::add);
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

	@Test
	public void aNameTypedInTheSearchBarIsAddedWithTheTypePickedUnderItLookedUpAndShown() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "Adam", "NORMAL");
		TrackerPanel panel = panel(Runnable::run);
		assertFalse(texts(panel).contains("Ironman"));

		type(panel, "B0aty");
		MaterialTab ironman = (MaterialTab) all(panel).stream()
			.filter(component -> component instanceof MaterialTab && "Ironman".equals(((MaterialTab) component).getToolTipText()))
			.findFirst().orElseThrow();
		select(ironman);
		enter(panel);
		scheduler.runAll();
		settle();

		assertEquals(Collections.singletonList(HiscoreEndpoint.IRONMAN), hiscores.endpoints);
		assertEquals("B0aty", picker(panel).getSelectedItem());
		assertEquals("", search(panel).getText());
		assertTrue(texts(panel).toString(), texts(panel).stream().anyMatch(text -> text.startsWith("Total ")));
		assertTrue(button(panel, "−").isEnabled());
	}

	@Test
	public void aNameThatIsNotAPlayerNameIsNotAddedAndSaysWhy() throws Exception
	{
		TrackerPanel panel = panel(Runnable::run);
		type(panel, "not a name!!");
		enter(panel);
		scheduler.runAll();
		settle();

		assertTrue(texts(panel).contains("\"not a name!!\" is not a player name"));
		assertEquals(0, picker(panel).getItemCount());
	}

	@Test
	public void aRemovedPlayerLeavesThePickerAndTheLastLeavesAHint() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "B0aty", "NORMAL");
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "NORMAL");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		assertEquals(2, picker(panel).getItemCount());

		picker(panel).setSelectedItem("B0aty");
		click(panel, "−");
		assertTrue(texts(panel).contains("Remove B0aty and its history?"));
		click(panel, "No");
		assertFalse(texts(panel).contains("Remove B0aty and its history?"));
		assertEquals(2, picker(panel).getItemCount());

		click(panel, "−");
		click(panel, "Yes");
		scheduler.runAll();
		settle();
		assertEquals("Framed", picker(panel).getItemAt(0));
		assertEquals(1, picker(panel).getItemCount());

		tracker.remove("Framed");
		scheduler.runAll();
		settle();
		assertEquals(0, picker(panel).getItemCount());
		assertTrue(texts(panel).contains("Add a player with the search bar"));
		assertFalse(button(panel, "−").isEnabled());
	}

	@Test
	public void refreshLooksUpThePlayerOnScreenFirstAndShowsTheProgress() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "B0aty", "NORMAL");
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "NORMAL");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		picker(panel).setSelectedItem("Framed");

		button(panel, "↻").doClick();
		scheduler.runFor(Duration.ZERO);
		settle();
		assertEquals(Collections.singletonList("framed"), hiscores.requests);
		assertTrue(texts(panel).contains("Checking 2 of 2"));

		scheduler.runAll();
		settle();
		assertEquals(Arrays.asList("framed", "b0aty"), hiscores.requests);
		assertFalse(texts(panel).contains("Checking 2 of 2"));
		assertTrue("the numbers of the player on screen are painted again",
			texts(panel).stream().anyMatch(text -> text.startsWith("Total ")));
	}

	@Test
	public void theGroupTabShowsWhatEachMemberAndTheGroupGainedAndAClickShowsTheMember() throws Exception
	{
		clock.set("2026-12-01T12:00:00Z");
		store.record("B0aty", snapshot(10_000));
		store.record("Framed", snapshot(20_000));
		clock.set("2026-12-12T10:00:00Z");
		store.record("B0aty", snapshot(15_000));
		store.record("Framed", snapshot(21_000));
		settings.values.put(Tracker.ROSTER_KEY + "B0aty", "NORMAL");
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "NORMAL");
		settings.values.put(Tracker.ROSTER_KEY + "Adam", "NORMAL");
		settings.values.put(Tracker.MEMBERS_KEY, "b0aty,framed");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		assertFalse("the tab needs the setting", texts(panel).contains("Group"));

		groupSetting = true;
		panel.tabs();
		select((MaterialTab) reading(panel, "Group"));
		click(panel, "Week");
		List<String> texts = texts(panel);
		assertSequence(texts, "▾ This week", "+6,000 XP", "B0aty", "+5,000 XP", "4 levels", "Framed", "+1,000 XP", "1 level");
		assertSequence(texts, "▾ Group gains", "Gained · top member", "+6,000", "XP · most B0aty");
		assertFalse("the search bar is on the Players tab", texts.contains("Total"));

		Component row = reading(panel, "Framed").getParent().getParent().getParent();
		row.dispatchEvent(new MouseEvent(row, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 1, 1, false));
		settle();
		assertEquals("Framed", picker(panel).getSelectedItem());
		assertTrue(texts(panel).contains("+1,000"));
	}

	/** A panel on the store and a new tracker, which builds its views with the executor. */
	private TrackerPanel panel(Executor executor)
	{
		tracker = new Tracker(hiscores.client(), store, scheduler, scheduler.clock(), settings);
		return new TrackerPanel(store, tracker, executor, clock, GREY_SQUARES, config);
	}

	/** A panel with the player of the canvas in its picker, and no history. */
	private TrackerPanel panel() throws InterruptedException, InvocationTargetException
	{
		TrackerPanel panel = panel(Runnable::run);
		panel.players(Collections.singletonMap("Tin Whistle", HiscoreEndpoint.IRONMAN));
		settle();
		return panel;
	}

	/** A player of total level 2,104 who gained five skills, three bosses, two clue tiers and an activity in the sample week. */
	private static PlayerView view(State state)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		Map<HiscoreSkill, Long> gains = new EnumMap<>(HiscoreSkill.class);
		if (state == State.RECORD)
		{
			for (HiscoreSkill skill : HiscoreSkill.values())
			{
				boolean xp = skill.getType() == HiscoreSkillType.SKILL;
				entries.put(skill, xp ? skill(1_999_999, 200_000_000) : new Skill(1_999_999, 99_999, -1));
				gains.put(skill, xp ? 200_000_000L : 99_999L);
			}
			entries.put(HiscoreSkill.OVERALL, new Skill(1, 2_376, 4_800_000_000L));
			gains.put(HiscoreSkill.OVERALL, 4_800_000_000L);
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
				else if (i % 3 > 0)
				{
					entries.put(skill, new Skill(1000, i * 37, -1));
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
			entries.put(HiscoreSkill.ALCHEMICAL_HYDRA, new Skill(1000, 1_260, -1));
			entries.put(HiscoreSkill.BARROWS_CHESTS, new Skill(1000, 212, -1));
			entries.put(HiscoreSkill.WINTERTODT, new Skill(1000, 104_210, -1));
			entries.put(HiscoreSkill.CLUE_SCROLL_ALL, new Skill(1000, 318, -1));
			entries.put(HiscoreSkill.CLUE_SCROLL_ELITE, new Skill(1000, 57, -1));
			entries.remove(HiscoreSkill.CLUE_SCROLL_MASTER);
			entries.put(HiscoreSkill.LAST_MAN_STANDING, new Skill(1000, 512, -1));
			entries.remove(HiscoreSkill.PVP_ARENA_RANK);
			entries.put(HiscoreSkill.SOUL_WARS_ZEAL, new Skill(1000, 1_150, -1));
			entries.put(HiscoreSkill.COLOSSEUM_GLORY, new Skill(1000, 8_400, -1));
			entries.put(HiscoreSkill.COLLECTIONS_LOGGED, new Skill(1000, 604, -1));
		}
		if (state == State.SAMPLE)
		{
			gains.put(HiscoreSkill.OVERALL, 1_284_300L);
			gains.put(HiscoreSkill.RANGED, 722_400L);
			gains.put(HiscoreSkill.HITPOINTS, 240_800L);
			gains.put(HiscoreSkill.SLAYER, 188_300L);
			gains.put(HiscoreSkill.HERBLORE, 91_600L);
			gains.put(HiscoreSkill.FARMING, 41_200L);
			gains.put(HiscoreSkill.ALCHEMICAL_HYDRA, 140L);
			gains.put(HiscoreSkill.BARROWS_CHESTS, 3L);
			gains.put(HiscoreSkill.WINTERTODT, 1_450L);
			gains.put(HiscoreSkill.CLUE_SCROLL_ALL, 2L);
			gains.put(HiscoreSkill.CLUE_SCROLL_ELITE, 2L);
			gains.put(HiscoreSkill.COLLECTIONS_LOGGED, 5L);
		}
		Snapshot latest = new Snapshot(entries);
		return new PlayerView("Tin Whistle", HiscoreEndpoint.IRONMAN, PlayerView.Span.WEEK, 0, TODAY.minusDays(6), TODAY, true,
			latest, start(latest, gains), latest, gains);
	}

	/** The numbers at the start of the week: the newest less the gains. */
	private static Snapshot start(Snapshot latest, Map<HiscoreSkill, Long> gains)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		latest.entries().forEach((skill, entry) ->
		{
			long gain = gains.getOrDefault(skill, 0L);
			entries.put(skill, skill.getType() == HiscoreSkillType.SKILL
				? skill(-1, entry.getExperience() - gain)
				: new Skill(-1, (int) (entry.getLevel() - gain), -1));
		});
		return new Snapshot(entries);
	}

	private static Skill skill(int rank, long xp)
	{
		return new Skill(rank, Math.min(99, Experience.getLevelForXp((int) xp)), xp);
	}

	/** A player with only Attack, so that the overall XP is the Attack XP. */
	private static Snapshot snapshot(long attackXp)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(HiscoreSkill.class);
		entries.put(HiscoreSkill.ATTACK, skill(1000, attackXp));
		entries.put(HiscoreSkill.OVERALL, skill(1000, attackXp));
		return new Snapshot(entries);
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
			String text = text(component);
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

	/** The component and all that it holds, without what is hidden. */
	private static List<Component> all(Component component)
	{
		List<Component> all = new ArrayList<>();
		if (!component.isVisible())
		{
			return all;
		}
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

	@Nullable
	private static String text(Component component)
	{
		return component instanceof JLabel ? ((JLabel) component).getText()
			: component instanceof AbstractButton ? ((AbstractButton) component).getText() : null;
	}

	/** The texts of the labels and buttons, in the order of the panel. */
	private static List<String> texts(TrackerPanel panel)
	{
		return all(panel).stream().map(TrackerPanelTest::text).filter(text -> text != null && !text.isEmpty()).collect(Collectors.toList());
	}

	/** The cells of one number column: their digits start on one edge, and the widest ends at the right of the column. */
	private static void assertColumn(String column, TrackerPanel panel, List<JLabel> cells)
	{
		assertFalse(column, cells.isEmpty());
		Set<Integer> starts = new HashSet<>();
		int end = 0;
		for (JLabel cell : cells)
		{
			String text = cell.getText();
			String sign = text.startsWith("#") || text.startsWith("+") ? text.substring(0, 1) : "";
			FontMetrics metrics = cell.getFontMetrics(cell.getFont());
			int start = x(panel, cell) + cell.getInsets().left + metrics.stringWidth(sign);
			starts.add(start);
			end = Math.max(end, start + metrics.stringWidth(text.substring(sign.length())));
		}
		assertEquals(column, 1, starts.size());
		assertEquals(column, x(panel, cells.get(0)) + cells.get(0).getWidth(), end);
	}

	/** The labels from the title of one section to the title of the next. */
	private static List<JLabel> between(TrackerPanel panel, String from, @Nullable String to)
	{
		int top = y(panel, reading(panel, from));
		int bottom = to == null ? Integer.MAX_VALUE : y(panel, reading(panel, to));
		return labels(panel).stream().filter(label -> y(panel, label) > top && y(panel, label) < bottom).collect(Collectors.toList());
	}

	private static Component reading(TrackerPanel panel, String text)
	{
		return all(panel).stream().filter(component -> text.equals(text(component))).findFirst()
			.orElseThrow(() -> new AssertionError("nothing reads " + text));
	}

	private static List<JLabel> filter(List<JLabel> labels, String pattern)
	{
		return labels.stream().filter(label -> label.getText().matches(pattern)).collect(Collectors.toList());
	}

	private static JLabel label(List<JLabel> labels, String text)
	{
		return labels.stream().filter(label -> text.equals(label.getText())).findFirst()
			.orElseThrow(() -> new AssertionError("no label " + text));
	}

	private static int x(TrackerPanel panel, Component component)
	{
		return SwingUtilities.convertPoint(component, 0, 0, panel).x;
	}

	private static int y(TrackerPanel panel, Component component)
	{
		return SwingUtilities.convertPoint(component, 0, 0, panel).y;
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

	private static IconTextField search(TrackerPanel panel)
	{
		return (IconTextField) all(panel).stream().filter(IconTextField.class::isInstance).findFirst().orElseThrow();
	}

	/** Types in the search bar, on the client thread as the bar asks. */
	private static void type(TrackerPanel panel, String text) throws InterruptedException, InvocationTargetException
	{
		SwingUtilities.invokeAndWait(() -> search(panel).setText(text));
		settle();
	}

	private static void select(MaterialTab tab) throws InterruptedException, InvocationTargetException
	{
		SwingUtilities.invokeAndWait(() -> ((MaterialTabGroup) tab.getParent()).select(tab));
		settle();
	}

	/** Presses Enter in the search bar. */
	private static void enter(TrackerPanel panel) throws InterruptedException, InvocationTargetException
	{
		JTextField field = all(search(panel)).stream().filter(JTextField.class::isInstance).map(JTextField.class::cast).findFirst().orElseThrow();
		SwingUtilities.invokeAndWait(field::postActionEvent);
		settle();
	}

	private static AbstractButton button(TrackerPanel panel, String text)
	{
		return (AbstractButton) reading(panel, text);
	}

	private static void click(TrackerPanel panel, String text) throws InterruptedException, InvocationTargetException
	{
		button(panel, text).doClick();
		settle();
	}

	/**
	 * Waits for what the panel handed to the client thread: a notice of the tracker, then the view
	 * that its load posts in a second turn.
	 */
	private static void settle() throws InterruptedException, InvocationTargetException
	{
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
	}
}
