package com.advancedxptracker;

import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.Skill;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TrackerTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final ManualScheduler scheduler = new ManualScheduler();
	private final Hiscores hiscores = new Hiscores(scheduler);
	private final Settings settings = new Settings();
	private final List<String> updated = new ArrayList<>();
	private final List<String> progress = new ArrayList<>();
	private final List<Map<String, HiscoreEndpoint>> rosters = new ArrayList<>();
	private final List<List<String>> groups = new ArrayList<>();
	private File dir;
	private SnapshotStore store;
	private Tracker tracker;

	@Before
	public void setUp()
	{
		dir = new File(folder.getRoot(), "hiscores-tracker");
		store = new SnapshotStore(Filepath.Unchecked.getRooted(dir.toPath()), new Gson(), scheduler.clock());
	}

	/** A name that the user added before the tracker was made. */
	private void track(String name, HiscoreEndpoint type)
	{
		settings.values.put(Tracker.ROSTER_KEY + name, type.name());
	}

	/** The tracker, made at its first use, so that it reads the roster as the test set it. */
	private Tracker tracker()
	{
		if (tracker != null)
		{
			return tracker;
		}
		tracker = new Tracker(hiscores.client(), store, scheduler, scheduler.clock(), settings);
		tracker.listen(new Tracker.Listener()
		{
			@Override
			public void roster(Map<String, HiscoreEndpoint> players)
			{
				rosters.add(new TreeMap<>(players));
			}

			@Override
			public void group(List<String> members)
			{
				groups.add(members);
			}

			@Override
			public void updated(String player)
			{
				updated.add(player);
			}

			@Override
			public void progress(int done, int total)
			{
				progress.add(done + "/" + total);
			}
		});
		return tracker;
	}

	@Test
	public void afterAPassEachPlayerOfTheRosterHasARowOfTodayWithTheNewBoss() throws IOException
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);

		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Arrays.asList("B0aty", "Framed"), updated);
		assertEquals(Arrays.asList("0/2", "1/2", "2/2"), progress);
		assertEquals(new Skill(309016, 126, -1), Objects.requireNonNull(store.latest("B0aty")).get(HiscoreSkill.BRUTUS));
		assertNotNull(store.latest("Framed"));
	}

	@Test
	public void theListenerHearsTheRosterAtOnceAndAfterEachChange()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		tracker().add("Zed", HiscoreEndpoint.IRONMAN);
		tracker().remove("B0aty");
		tracker().start("Zed", HiscoreEndpoint.IRONMAN);
		scheduler.runAll();

		Map<String, HiscoreEndpoint> both = new TreeMap<>();
		both.put("B0aty", HiscoreEndpoint.NORMAL);
		both.put("Zed", HiscoreEndpoint.IRONMAN);
		assertEquals(Arrays.asList(Collections.singletonMap("B0aty", HiscoreEndpoint.NORMAL), both,
			Collections.singletonMap("Zed", HiscoreEndpoint.IRONMAN)), rosters);
	}

	@Test
	public void aPassWithNoChangeTellsTheListenerOfNoUpdate()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		tracker().refreshAll();
		scheduler.runAll();
		updated.clear();

		scheduler.runFor(Tracker.SKIP);
		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Collections.emptyList(), updated);
		assertEquals(2, hiscores.requests.size());
	}

	@Test
	public void oneRequestIsInFlightAndTheNextStartsAGapAfterTheAnswer()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);
		hiscores.delay = Duration.ofSeconds(5);

		tracker().refreshAll();
		scheduler.runFor(Duration.ZERO);
		assertEquals(Collections.singletonList("b0aty"), hiscores.requests);

		scheduler.runFor(Tracker.GAP.minusMillis(1));
		assertEquals(1, hiscores.requests.size());

		scheduler.runFor(Duration.ofMillis(1));
		assertEquals(Arrays.asList("b0aty", "framed"), hiscores.requests);
	}

	@Test
	public void aRefreshDuringAPassStartsNoSecondPass()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);
		hiscores.delay = Duration.ofSeconds(5);

		tracker().refreshAll();
		scheduler.runFor(Duration.ofSeconds(1));
		tracker().refreshAll();
		tracker().start("B0aty", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(Arrays.asList("b0aty", "framed"), hiscores.requests);
	}

	@Test
	public void aLoginDuringAPassLooksUpTheLoggedInPlayerAtItsEnd()
	{
		track("Framed", HiscoreEndpoint.NORMAL);
		track("Zed", HiscoreEndpoint.NORMAL);

		tracker().refreshAll();
		scheduler.runFor(Duration.ZERO);
		tracker().start("B0aty", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(Arrays.asList("framed", "zed", "b0aty"), hiscores.requests);
		assertEquals("3/3", progress.get(progress.size() - 1));
	}

	@Test
	public void thePlayerOnScreenComesFirstThenTheLoggedInPlayerThenTheOthersByName()
	{
		for (String name : new String[]{"Zed", "alice", "Bob", "Me Myself"})
		{
			track(name, HiscoreEndpoint.NORMAL);
		}

		tracker().viewing("bob");
		tracker().start("Me Myself", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(Arrays.asList("bob", "me myself", "alice", "zed"), hiscores.requests);
	}

	@Test
	public void theLoggedInPlayerIsAlwaysLookedUpOnTheHiscoresOfItsAccountType() throws IOException
	{
		track("Framed", HiscoreEndpoint.NORMAL);

		tracker().start("B0aty", HiscoreEndpoint.IRONMAN);
		scheduler.runAll();

		assertEquals(Arrays.asList("b0aty", "framed"), hiscores.requests);
		assertEquals(Arrays.asList(HiscoreEndpoint.IRONMAN, HiscoreEndpoint.NORMAL), hiscores.endpoints);
		assertNotNull(store.latest("B0aty"));
	}

	@Test
	public void theLoggedInPlayerTakesThePlaceOfTheNameTheUserAddedForIt()
	{
		track("b0aty", HiscoreEndpoint.NORMAL);

		tracker().start("B0aty", HiscoreEndpoint.HARDCORE_IRONMAN);
		scheduler.runAll();

		assertEquals(Collections.singletonMap("accounttype_B0aty", "HARDCORE_IRONMAN"), settings.values);
		assertEquals(Collections.singletonList("b0aty"), hiscores.requests);
	}

	@Test
	public void aPlayerNotOnTheHiscoresCountsAsChecked() throws IOException
	{
		track("Nobody Here", HiscoreEndpoint.NORMAL);
		track("Zz Last", HiscoreEndpoint.NORMAL);
		hiscores.answers.put("zz last", "hiscores-framed.json");

		tracker().refreshAll();
		scheduler.runAll();

		assertNull(store.latest("Nobody Here"));
		assertEquals(Collections.singletonList("Zz Last"), updated);
		assertTrue(progress.contains("2/2"));
	}

	@Test
	public void aFailedLookupDoublesTheGapAndItsPlayerIsTriedOnceMoreAtTheBack()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);
		hiscores.failures.put("b0aty", 1);

		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Arrays.asList("b0aty", "framed", "b0aty"), hiscores.requests);
		assertEquals(Arrays.asList(0L, 2000L, 3000L), hiscores.times);
		assertEquals(Arrays.asList("Framed", "B0aty"), updated);
		assertEquals(Arrays.asList("0/2", "1/2", "2/2"), progress);
	}

	@Test
	public void aSecondFailureCountsThePlayerAsCheckedAndTheNextPassTriesItAgain()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);
		hiscores.failures.put("b0aty", 2);

		tracker().refreshAll();
		scheduler.runAll();
		assertEquals(Arrays.asList("b0aty", "framed", "b0aty"), hiscores.requests);
		assertEquals("2/2", progress.get(progress.size() - 1));

		tracker().refreshAll();
		scheduler.runAll();
		assertEquals(Arrays.asList("b0aty", "framed", "b0aty", "b0aty"), hiscores.requests);
		assertEquals(Collections.singletonList("B0aty"), updated.subList(1, 2));
	}

	@Test
	public void whenTheHiscoresKeepFailingTheGapStopsAtTheLimitAndThePassStops()
	{
		for (char c = 'a'; c <= 'j'; c++)
		{
			track("player " + c, HiscoreEndpoint.NORMAL);
			hiscores.failures.put("player " + c, Integer.MAX_VALUE);
		}

		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Arrays.asList(0L, 2000L, 6000L, 14000L, 30000L, 60000L), hiscores.times);
		assertEquals("0/0", progress.get(progress.size() - 1));
	}

	@Test
	public void aStopDropsWhatIsLeftOfThePass()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);

		tracker().refreshAll();
		scheduler.runFor(Duration.ZERO);
		tracker().stop();
		scheduler.runAll();

		assertEquals(Collections.singletonList("b0aty"), hiscores.requests);
		assertEquals(Arrays.asList("0/2", "1/2", "1/1"), progress);
	}

	@Test
	public void aPlayerCheckedAMomentAgoIsSkipped()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Nobody Here", HiscoreEndpoint.NORMAL);
		tracker().refreshAll();
		scheduler.runAll();
		assertEquals(2, hiscores.requests.size());

		tracker().start("B0aty", HiscoreEndpoint.NORMAL);
		tracker().refreshAll();
		scheduler.runFor(Tracker.SKIP.minusSeconds(10));
		assertEquals(2, hiscores.requests.size());
		assertEquals("0/0", progress.get(progress.size() - 1));

		scheduler.runFor(Duration.ofSeconds(10));
		tracker().refreshAll();
		scheduler.runAll();
		assertEquals(4, hiscores.requests.size());
	}

	@Test
	public void theRosterIsReadFromTheAccountTypeKeysOfTheOldVersions()
	{
		settings.values.put("accounttype_b0aty", "IRONMAN");
		settings.values.put("accounttype_framed", "NORMAL");
		settings.values.put("accounttype_not a name!", "NORMAL");
		settings.values.put("accounttype_zed", "NO_SUCH_TYPE");
		settings.values.put("lastSelectedPlayer", "b0aty");

		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Arrays.asList("b0aty", "framed"), hiscores.requests);
		assertEquals(Arrays.asList(HiscoreEndpoint.IRONMAN, HiscoreEndpoint.NORMAL), hiscores.endpoints);
	}

	@Test
	public void anAddedIronmanIsKeptAndLookedUpOnTheIronmanHiscoresAtOnce()
	{
		tracker().add("B0aty", HiscoreEndpoint.IRONMAN);
		scheduler.runAll();

		assertEquals(Collections.singletonMap("accounttype_B0aty", "IRONMAN"), settings.values);
		assertEquals(Collections.singletonList(HiscoreEndpoint.IRONMAN), hiscores.endpoints);
		assertEquals(Collections.singletonList("B0aty"), updated);
	}

	@Test
	public void aPlayerAddedDuringAPassIsLookedUpAtItsEnd()
	{
		track("Framed", HiscoreEndpoint.NORMAL);
		track("Zed", HiscoreEndpoint.NORMAL);

		tracker().refreshAll();
		scheduler.runFor(Duration.ZERO);
		tracker().add("B0aty", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(Arrays.asList("framed", "zed", "b0aty"), hiscores.requests);
		assertEquals(Arrays.asList("0/2", "1/2", "1/3", "2/3", "3/3"), progress);
	}

	@Test(expected = IllegalArgumentException.class)
	public void anAddOfSomethingThatIsNotAPlayerNameIsRefused()
	{
		tracker().add("not a name!", HiscoreEndpoint.NORMAL);
	}

	@Test
	public void aRemovedPlayerIsGoneFromTheRosterAndFromDisk() throws IOException
	{
		track("B0aty", HiscoreEndpoint.NORMAL);
		track("Framed", HiscoreEndpoint.NORMAL);
		tracker().refreshAll();
		scheduler.runAll();
		assertTrue(new File(dir, "b0aty.json").exists());

		tracker().remove("b0aty");
		scheduler.runFor(Tracker.SKIP);
		tracker().refreshAll();
		scheduler.runAll();

		assertEquals(Collections.singletonMap("accounttype_Framed", "NORMAL"), settings.values);
		assertNull(store.latest("B0aty"));
		assertFalse(new File(dir, "b0aty.json").exists());
		assertEquals(Arrays.asList("b0aty", "framed", "framed"), hiscores.requests);
	}

	@Test
	public void aLoginWithTheSameNameAndAccountTypeWritesNoConfig()
	{
		track("B0aty", HiscoreEndpoint.NORMAL);

		tracker().start("B0aty", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(0, settings.writes);
	}

	@Test
	public void theGroupIsTrackedAfterALoginWithNoOtherStep()
	{
		tracker().start("Me\u00a0Myself", HiscoreEndpoint.IRONMAN);
		tracker().group(Arrays.asList("Me\u00a0Myself", "B0aty", "Framed", "Zed\u00a0Member"));
		scheduler.runAll();

		assertEquals(Arrays.asList("me myself", "b0aty", "framed", "zed member"), hiscores.requests);
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("accounttype_Me Myself", "IRONMAN");
		expected.put("accounttype_B0aty", "NORMAL");
		expected.put("accounttype_Framed", "NORMAL");
		expected.put("accounttype_Zed Member", "NORMAL");
		expected.put(Tracker.GROUP_KEY, "b0aty,framed,zed_member");
		expected.put(Tracker.MEMBERS_KEY, "me_myself,b0aty,framed,zed_member");
		assertEquals(expected, settings.values);
	}

	@Test
	public void theListenerHearsTheTrackedMembersOfTheGroupAndANewTrackerReadsThem()
	{
		tracker().group(Arrays.asList("B0aty", "Framed"));
		scheduler.runAll();
		tracker.remove("Framed");
		scheduler.runAll();
		assertEquals(Arrays.asList(Arrays.asList("B0aty", "Framed"), Collections.singletonList("B0aty")), groups.subList(groups.size() - 2, groups.size()));

		tracker = null;
		groups.clear();
		tracker();
		scheduler.runAll();
		assertEquals(Collections.singletonList(Collections.singletonList("B0aty")), groups);
	}

	@Test
	public void aMemberWhoLeftTheGroupIsRemovedWithItsHistory() throws IOException
	{
		tracker().group(Arrays.asList("B0aty", "Framed"));
		scheduler.runAll();
		assertTrue(new File(dir, "b0aty.json").exists());

		tracker().group(Collections.singletonList("Framed"));
		scheduler.runAll();

		assertEquals(Arrays.asList("accounttype_Framed", Tracker.GROUP_KEY, Tracker.MEMBERS_KEY), new ArrayList<>(settings.values.keySet()));
		assertEquals("framed", settings.values.get(Tracker.GROUP_KEY));
		assertNull(store.latest("B0aty"));
		assertFalse(new File(dir, "b0aty.json").exists());
	}

	@Test
	public void aNameThatTheUserAddedStaysWhenItsPlayerLeavesTheGroup()
	{
		track("B0aty", HiscoreEndpoint.IRONMAN);

		tracker().group(Arrays.asList("B0aty", "Framed"));
		scheduler.runAll();
		tracker().group(Collections.emptyList());
		scheduler.runAll();

		assertEquals(Collections.singletonMap("accounttype_B0aty", "IRONMAN"), settings.values);
	}

	@Test
	public void theLoggedInPlayerStaysWhenItLeavesTheGroup()
	{
		tracker().group(Arrays.asList("B0aty", "Framed"));
		tracker().start("B0aty", HiscoreEndpoint.IRONMAN);
		tracker().group(Collections.singletonList("Framed"));
		scheduler.runAll();

		assertEquals("IRONMAN", settings.values.get("accounttype_B0aty"));
	}

	@Test
	public void theGroupComesAfterTheLoggedInPlayerAndBeforeTheOthers()
	{
		track("Alice", HiscoreEndpoint.NORMAL);
		track("Zed Member", HiscoreEndpoint.NORMAL);
		settings.values.put(Tracker.GROUP_KEY, "zed_member");

		tracker().start("Me Myself", HiscoreEndpoint.NORMAL);
		scheduler.runAll();

		assertEquals(Arrays.asList("me myself", "zed member", "alice"), hiscores.requests);
	}

	@Test
	public void theSameGroupAgainCostsNoRequestAndWritesNoConfig()
	{
		tracker().group(Collections.singletonList("B0aty"));
		scheduler.runAll();
		int writes = settings.writes;

		tracker().group(Collections.singletonList("b0aty"));
		scheduler.runAll();

		assertEquals(writes, settings.writes);
		assertEquals(Collections.singletonList("b0aty"), hiscores.requests);
	}

	@Test
	public void aGroupMemberRemovedByTheUserLeavesTheListOfTheGroup()
	{
		tracker().group(Arrays.asList("B0aty", "Framed"));
		scheduler.runAll();

		tracker().remove("B0aty");
		scheduler.runAll();

		assertEquals("framed", settings.values.get(Tracker.GROUP_KEY));
		assertFalse(settings.values.containsKey("accounttype_B0aty"));
	}
}

