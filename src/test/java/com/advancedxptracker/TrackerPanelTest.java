package com.advancedxptracker;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.awt.FontMetrics;
import java.awt.Insets;
import java.awt.event.MouseEvent;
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
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import javax.swing.CellRendererPane;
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
import static com.advancedxptracker.Panels.GREY_SQUARES;
import static com.advancedxptracker.Panels.all;
import static com.advancedxptracker.Panels.button;
import static com.advancedxptracker.Panels.click;
import static com.advancedxptracker.Panels.paint;
import static com.advancedxptracker.Panels.range;
import static com.advancedxptracker.Panels.reading;
import static com.advancedxptracker.Panels.settle;
import static com.advancedxptracker.Panels.text;
import static com.advancedxptracker.Panels.texts;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Paints the panel with the look and fonts of RuneLite in three states: a sample week, no gain,
 * and the widest value that each place can hold.
 */
public class TrackerPanelTest
{
	private static final LocalDate TODAY = LocalDate.parse("2026-12-12");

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
		SAMPLE, NO_GAIN, RECORD,
		/** A year of a 200M skill and of skills from level 10 and 50 to 99. */
		BIG_YEAR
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

			// With the largest numbers everywhere, the names after them end in an ellipsis, and no number is cut.
			List<String> cut = cutOff(panel);
			if (state == State.RECORD)
			{
				cut.removeIf(text -> !text.matches("[+-]?[0-9][0-9.,kMB]*( xp| XP)? needs.*"));
			}
			assertEquals(state.name(), Collections.emptyList(), cut);
		}
	}

	@Test
	public void eachSkillShowsItsLevelNameGainAndExactXpAndNoRank() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		List<String> texts = texts(panel);

		assertSequence(texts, "98", "Ranged", "+722,400 xp", "12,632,910 xp", "88", "90", "Prayer", "+600,000 xp", "5,440,829 xp");
		assertSequence(texts, "99", "Attack", "13,401,234 xp", "99", "Defence");
		assertFalse(texts.toString(), texts.stream().anyMatch(text -> text.startsWith("#") && !text.startsWith("#45,000")));
		assertTrue(texts.contains("Total 2,104 · 230M XP · #45,000"));
	}

	@Test
	public void aSkillOfAnEarlierPeriodShowsItsLevelsAndXpAtTheEndOfThatPeriod() throws Exception
	{
		Map<HiscoreSkill, Skill> now = new EnumMap<>(HiscoreSkill.class);
		now.put(HiscoreSkill.PRAYER, skill(1000, 8_771_558));
		Map<HiscoreSkill, Skill> then = new EnumMap<>(HiscoreSkill.class);
		then.put(HiscoreSkill.PRAYER, skill(-1, 5_346_332));
		Map<HiscoreSkill, Skill> before = new EnumMap<>(HiscoreSkill.class);
		before.put(HiscoreSkill.PRAYER, skill(-1, 4_385_776));
		Map<HiscoreSkill, Long> gains = Collections.singletonMap(HiscoreSkill.PRAYER, 960_556L);
		TrackerPanel panel = panel();
		panel.show(new PlayerView("Tin Whistle", HiscoreEndpoint.IRONMAN, PlayerView.Span.WEEK, 1, TODAY.minusDays(13), TODAY.minusDays(7), true,
			new Snapshot(now), new Snapshot(before), new Snapshot(then), new EnumMap<>(gains)));

		List<String> skills = texts(panel).subList(texts(panel).indexOf("▾ Skills"), texts(panel).size());
		assertSequence(skills, "88", "90", "Prayer", "+960,556 xp", "5,346,332 xp");
		assertFalse(skills.toString(), skills.contains("95"));
	}

	@Test
	public void everyNumberFitsInTheWidthOfThePanel() throws Exception
	{
		for (State state : State.values())
		{
			TrackerPanel panel = panel();
			panel.show(view(state));
			paint(panel);
			javax.swing.JViewport viewport = (javax.swing.JViewport) all(panel).stream().filter(javax.swing.JViewport.class::isInstance).findFirst().orElseThrow();
			int right = x(panel, viewport) + viewport.getWidth();
			for (JLabel label : labels(panel))
			{
				if (label.getText() != null && label.getText().matches(".*[0-9].*") && SwingUtilities.isDescendingFrom(label, viewport))
				{
					assertTrue(state + ": " + label.getText() + " ends at " + (x(panel, label) + label.getWidth()) + " past " + right,
						x(panel, label) + label.getWidth() <= right);
				}
			}
			// A number is never cut; a long text after it, such as the name of a clue tier, may end in an ellipsis.
			assertEquals(state.name(), Collections.emptyList(),
				cutOff(panel).stream().filter(cut -> cut.matches("[+-]?[0-9][0-9.,kMB]*( xp| XP)? needs.*")).collect(Collectors.toList()));
		}
	}

	@Test
	public void aSkillTellsItsExactNumbersInATooltipAlsoWhenTheyAreShort() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.BIG_YEAR));
		paint(panel);

		assertTrue(texts(panel).contains("99.9M xp"));
		List<String> tips = all(panel).stream().map(component -> component instanceof JComponent ? ((JComponent) component).getToolTipText() : null)
			.filter(Objects::nonNull).collect(Collectors.toList());
		assertTrue(tips.toString(), tips.contains("<html>Woodcutting<br>Level 99 · 99,999,999 XP<br>Rank #9<br>+60,000,000 XP this week</html>"));
		assertTrue(tips.toString(), tips.contains("<html>Defence<br>Level 99 · 13,109,153 XP<br>Rank #19,919<br>No gain this week</html>"));
	}

	@Test
	public void theRemoveQuestionShowsTheWholeNameOfALongName() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "Pimp Brisket", "NORMAL");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		click(panel, "−");
		paint(panel);

		assertTrue(texts(panel).contains("Remove Pimp Brisket and its history?"));
		assertEquals(Collections.emptyList(), cutOff(panel));
	}

	@Test
	public void theTypeOfATrackedNameIsNotKeptForAnotherName() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "Bob", "ULTIMATE_IRONMAN");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();

		type(panel, "Bob");
		type(panel, "Bobby");
		click(panel, "Add");
		scheduler.runAll();
		settle();
		assertEquals("NORMAL", settings.get(Tracker.ROSTER_KEY + "Bobby"));

		type(panel, "Zed");
		click(panel, "Ironman");
		click(panel, "Cancel");
		type(panel, "Amy");
		click(panel, "Add");
		scheduler.runAll();
		settle();
		assertEquals("NORMAL", settings.get(Tracker.ROSTER_KEY + "Amy"));
	}

	@Test
	public void saveWithTheSameTypeShowsThePlayer() throws Exception
	{
		for (String name : new String[]{"Alpha", "Framed", "Zulu"})
		{
			settings.values.put(Tracker.ROSTER_KEY + name, "NORMAL");
		}
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		assertEquals("Alpha", picker(panel).getSelectedItem());

		type(panel, "framed");
		click(panel, "Save");
		scheduler.runAll();
		settle();
		assertEquals("Framed", picker(panel).getSelectedItem());
	}

	@Test
	public void aNameTypedBeforeTheRosterHasItBecomesASave() throws Exception
	{
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		type(panel, "Zoe");
		assertTrue(texts(panel).contains("Add Zoe as"));

		SwingUtilities.invokeAndWait(() -> panel.players(Collections.singletonMap("Zoe", HiscoreEndpoint.IRONMAN)));
		settle();
		assertSequence(texts(panel), "Account type of Zoe", "Normal", "Ironman", "Hardcore", "Ultimate", "Also a hardcore who has died.", "Save");
	}

	@Test
	public void theNewLevelsOfTheSummaryStartOnOneEdge() throws Exception
	{
		TrackerPanel panel = panel();
		panel.show(view(State.SAMPLE));
		paint(panel);

		List<JLabel> summary = between(panel, "6 – 12 Dec", "▾ Skills");
		Set<Integer> starts = new HashSet<>();
		for (JLabel label : summary)
		{
			if (label.getIcon() != null && label.getText().matches("[0-9]+"))
			{
				starts.add(x(panel, label) + label.getIcon().getIconWidth() + label.getIconTextGap());
			}
		}
		assertEquals(starts.toString(), 1, starts.size());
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
			// The gain and the total XP of each skill end on the right edge of the rows.
			Set<Integer> ends = new HashSet<>();
			for (JLabel cell : filter(skills, "[+0-9].* xp"))
			{
				Insets insets = cell.getInsets();
				ends.add(x(panel, cell) + cell.getWidth() - insets.right);
				assertEquals(state + " " + cell.getText(), javax.swing.SwingConstants.RIGHT, cell.getHorizontalAlignment());
			}
			assertEquals(state + " skills " + ends, 1, ends.size());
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

		assertSequence(texts, "+1.28M XP", "+722,400", "XP · lvl 98", "+600,000", "XP · lvl 88", "90", "+240,800", "XP · lvl 99", "+188,300", "XP · lvl 94", "95");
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

		click(panel, "▾ Skills");
		click(panel, "▾ Activities");
		assertSequence(texts(panel), "▸ Skills", "Level · gained · XP", "▾ Bosses");
		assertSequence(texts(panel), "▸ Activities", "Score · gained");
		assertFalse(texts(panel).contains("LMS"));

		click(panel, "▸ Skills");
		assertSequence(texts(panel), "▾ Skills", "Level · gained · XP", "99", "Attack");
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
		assertSequence(texts(panel), "Add B0aty as", "Normal", "Ironman", "Hardcore", "Ultimate", "Main hiscores. Also group ironmen.", "Add", "Cancel");
		click(panel, "Ironman");
		assertTrue(texts(panel).contains("Also a hardcore who has died."));
		click(panel, "Add");
		scheduler.runAll();
		settle();

		assertEquals(Collections.singletonList(HiscoreEndpoint.IRONMAN), hiscores.endpoints);
		assertEquals("IRONMAN", settings.get(Tracker.ROSTER_KEY + "B0aty"));
		assertEquals("B0aty", picker(panel).getSelectedItem());
		assertEquals("", search(panel).getText());
		assertFalse(texts(panel).contains("Ironman"));
		assertTrue(texts(panel).toString(), texts(panel).stream().anyMatch(text -> text.startsWith("Total ")));
		assertTrue(button(panel, "−").isEnabled());
	}

	@Test
	public void enterInTheSearchBarAddsWithTheTypePicked() throws Exception
	{
		TrackerPanel panel = panel(Runnable::run);
		type(panel, "B0aty");
		click(panel, "Ultimate");
		enter(panel);
		scheduler.runAll();
		settle();

		assertEquals(Collections.singletonList(HiscoreEndpoint.ULTIMATE_IRONMAN), hiscores.endpoints);
	}

	@Test
	public void cancelAddsNothingAndHidesTheTypes() throws Exception
	{
		TrackerPanel panel = panel(Runnable::run);
		type(panel, "B0aty");
		click(panel, "Cancel");
		scheduler.runAll();
		settle();

		assertEquals("", search(panel).getText());
		assertFalse(texts(panel).contains("Normal"));
		assertTrue(hiscores.endpoints.isEmpty());
		assertEquals(0, picker(panel).getItemCount());
	}

	@Test
	public void aTrackedNameTypedShowsItsTypeAndSavesAnotherInItsPlace() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "HARDCORE_IRONMAN");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();

		type(panel, "framed");
		assertSequence(texts(panel), "Account type of Framed", "Normal", "Ironman", "Hardcore", "Ultimate", "Stops counting if they die.", "Save", "Cancel");
		click(panel, "Ironman");
		click(panel, "Save");
		scheduler.runAll();
		settle();

		assertEquals(HiscoreEndpoint.IRONMAN, hiscores.endpoints.get(hiscores.endpoints.size() - 1));
		assertEquals("IRONMAN", settings.get(Tracker.ROSTER_KEY + "Framed"));
		assertEquals("Framed", picker(panel).getSelectedItem());
		assertEquals(1, picker(panel).getItemCount());
	}

	/** Paints the panel with gains, a level-up and no gains, to {@code build/skills}. */
	@Test
	public void paintTheSkills() throws Exception
	{
		java.io.File dir = new java.io.File("build/skills");
		assertTrue(dir.isDirectory() || dir.mkdirs());
		for (State state : State.values())
		{
			TrackerPanel panel = panel();
			panel.show(view(state));
			javax.imageio.ImageIO.write(paint(panel), "png", new java.io.File(dir, state.name().toLowerCase(java.util.Locale.ROOT) + ".png"));
		}
	}

	/** Paints each step of adding a player, and of changing the type of one, to {@code build/add-player}. */
	@Test
	public void paintAddingAPlayer() throws Exception
	{
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "NORMAL");
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();
		java.io.File dir = new java.io.File("build/add-player");
		assertTrue(dir.isDirectory() || dir.mkdirs());

		shot(panel, dir, "1-panel");
		type(panel, "B0aty");
		shot(panel, dir, "2-typing-a-name");
		click(panel, "Ironman");
		shot(panel, dir, "3-ironman-picked");
		click(panel, "Add");
		scheduler.runAll();
		settle();
		shot(panel, dir, "4-added");
		type(panel, "framed");
		shot(panel, dir, "5-typing-a-tracked-name");
		assertEquals(Collections.emptyList(), cutOff(panel));
	}

	private static void shot(TrackerPanel panel, java.io.File dir, String name) throws Exception
	{
		java.awt.image.BufferedImage image = paint(panel);
		javax.imageio.ImageIO.write(image.getSubimage(0, 0, image.getWidth(), Math.min(image.getHeight(), 460)), "png", new java.io.File(dir, name + ".png"));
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
		assertFalse(texts(panel).toString(), texts(panel).contains("Add not a name!! as"));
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
		assertSequence(texts, "▾ Group gains", "Gained · top member", "+6,000", "XP · B0aty");
		assertFalse("the search bar is on the Players tab", texts.contains("Total"));

		Component row = reading(panel, "Framed").getParent().getParent().getParent();
		row.dispatchEvent(new MouseEvent(row, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 1, 1, false));
		settle();
		assertEquals("Framed", picker(panel).getSelectedItem());
		assertTrue(texts(panel).contains("+1,000"));
	}

	@Test
	public void aScoreThatWentDownReadsMinus() throws Exception
	{
		store.record("Tin Whistle", scores(10_000, 600, 12));
		clock.set("2026-12-12T20:00:00Z");
		store.record("Tin Whistle", scores(10_000, 560, 12));
		TrackerPanel panel = panel();

		assertSequence(texts(panel), "No XP gained", "-40", "560 LMS", "▾ Skills");
	}

	@Test
	public void theGroupTabShowsAPeriodInWhichNoMemberGainedXp() throws Exception
	{
		store.record("B0aty", scores(10_000, 600, 12));
		store.record("Framed", scores(20_000, 600, 3));
		clock.set("2026-12-12T20:00:00Z");
		store.record("Framed", scores(20_000, 600, 5));
		settings.values.put(Tracker.ROSTER_KEY + "B0aty", "NORMAL");
		settings.values.put(Tracker.ROSTER_KEY + "Framed", "NORMAL");
		settings.values.put(Tracker.MEMBERS_KEY, "b0aty,framed");
		groupSetting = true;
		TrackerPanel panel = panel(Runnable::run);
		scheduler.runAll();
		settle();

		select((MaterialTab) reading(panel, "Group"));
		settle();

		assertSequence(texts(panel), "No XP gained", "B0aty", "No gains today", "Framed", "2 kills");
		assertSequence(texts(panel), "▾ Group gains", "Gained · top member", "+2", "kills · Framed");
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
		if (state == State.BIG_YEAR)
		{
			entries.put(HiscoreSkill.ATTACK, skill(1, 200_000_000));
			entries.put(HiscoreSkill.WOODCUTTING, skill(9, 99_999_999));
			entries.put(HiscoreSkill.CONSTRUCTION, skill(12_000, 13_034_431));
			entries.put(HiscoreSkill.FIREMAKING, skill(13_000, 13_101_500));
			gains.put(HiscoreSkill.ATTACK, 50_000_000L);
			gains.put(HiscoreSkill.WOODCUTTING, 60_000_000L);
			// From level 10, and from level 50.
			gains.put(HiscoreSkill.CONSTRUCTION, 13_034_431L - 1_154L);
			gains.put(HiscoreSkill.FIREMAKING, 13_101_500L - 101_333L);
			gains.put(HiscoreSkill.OVERALL, gains.values().stream().mapToLong(Long::longValue).sum());
		}
		if (state == State.SAMPLE)
		{
			gains.put(HiscoreSkill.OVERALL, 1_284_300L);
			gains.put(HiscoreSkill.RANGED, 722_400L);
			// From level 88 to 90.
			gains.put(HiscoreSkill.PRAYER, 600_000L);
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

	/** A player with Attack, a score of Last Man Standing and kills of Zulrah. */
	private static Snapshot scores(long attackXp, int lms, int zulrah)
	{
		Map<HiscoreSkill, Skill> entries = new EnumMap<>(snapshot(attackXp).entries());
		entries.put(HiscoreSkill.LAST_MAN_STANDING, new Skill(1000, lms, -1));
		entries.put(HiscoreSkill.ZULRAH, new Skill(1000, zulrah, -1));
		return new Snapshot(entries);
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

	private static List<JLabel> labels(TrackerPanel panel)
	{
		return all(panel).stream().filter(JLabel.class::isInstance).map(JLabel.class::cast).collect(Collectors.toList());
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

}
