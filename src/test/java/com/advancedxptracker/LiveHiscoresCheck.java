package com.advancedxptracker;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.runelite.client.hiscore.HiscoreEndpoint;
import net.runelite.client.hiscore.HiscoreSkill;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/**
 * Looks up one public player on the live hiscores, and fails when the answer holds a name that
 * RuneLite does not know, such as a new boss. RuneLite drops such a name without a word, so the
 * plugin would not show it. Run it on demand with {@code ./gradlew liveCheck}; the usual test run
 * leaves it out, because it needs the network. It needs no login.
 */
public class LiveHiscoresCheck
{
	private static final String PLAYER = "B0aty";

	/** The names that RuneLite skips and that the plugin does not show. */
	private static final Set<String> NOT_SHOWN = Set.of(
		"Grid Points",
		"Deadman Points",
		"Bounty Hunter (Legacy) - Hunter",
		"Bounty Hunter (Legacy) - Rogue");

	@Test
	public void everyNameOfTheLiveHiscoresIsKnownToRuneLite() throws IOException, InterruptedException
	{
		JsonObject answer = lookUp();
		Set<String> known = Arrays.stream(HiscoreSkill.values()).map(HiscoreSkill::getName).collect(Collectors.toSet());
		List<String> unknown = names(answer).stream()
			.filter(name -> !known.contains(name) && !NOT_SHOWN.contains(name))
			.collect(Collectors.toList());
		assertTrue("The live hiscores hold names that RuneLite does not know: " + unknown, unknown.isEmpty());
	}

	/** The answer for the player. The hiscores answer about one lookup in ten with a 502, so it tries three times. */
	private static JsonObject lookUp() throws IOException, InterruptedException
	{
		Request request = new Request.Builder()
			.url(HiscoreEndpoint.NORMAL.getHiscoreURL().newBuilder().addQueryParameter("player", PLAYER).build())
			.build();
		OkHttpClient http = new OkHttpClient();
		String failure = null;
		for (int attempt = 0; attempt < 3; attempt++)
		{
			if (attempt > 0)
			{
				Thread.sleep(2000);
			}
			try (Response response = http.newCall(request).execute())
			{
				if (response.code() == 200)
				{
					return new JsonParser().parse(response.body().string()).getAsJsonObject();
				}
				failure = response.toString();
			}
		}
		throw new AssertionError("The hiscores answered " + failure);
	}

	/** The names of the skills, then of the bosses, clues and other activities. */
	private static List<String> names(JsonObject answer)
	{
		List<String> names = new ArrayList<>();
		for (String part : new String[]{"skills", "activities"})
		{
			for (JsonElement entry : answer.getAsJsonArray(part))
			{
				names.add(entry.getAsJsonObject().get("name").getAsString());
			}
		}
		return names;
	}
}
