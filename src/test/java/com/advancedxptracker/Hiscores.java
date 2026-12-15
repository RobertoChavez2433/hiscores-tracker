package com.advancedxptracker;

import com.google.gson.Gson;
import com.google.inject.Guice;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.runelite.client.hiscore.HiscoreClient;
import net.runelite.client.hiscore.HiscoreEndpoint;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * The hiscores of RuneLite, answering from the recorded files in the test resources. A name with
 * no file is not on the hiscores. A call blocks the scheduler of the test for {@link #delay}.
 */
final class Hiscores
{
	final List<String> requests = new ArrayList<>();
	final List<HiscoreEndpoint> endpoints = new ArrayList<>();
	final List<Long> times = new ArrayList<>();
	/** For each name, how many lookups in a row get a 502 before it is answered. */
	final Map<String, Integer> failures = new HashMap<>();
	final Map<String, String> answers = new HashMap<>();
	/** Answers that a test makes at the time of the lookup, as the JSON of the hiscores. They come before the files. */
	final Map<String, Supplier<String>> made = new HashMap<>();
	final ManualScheduler scheduler;
	Duration delay = Duration.ZERO;

	Hiscores(ManualScheduler scheduler)
	{
		this.scheduler = scheduler;
		answers.put("b0aty", "hiscores-b0aty.json");
		answers.put("framed", "hiscores-framed.json");
	}

	HiscoreClient client()
	{
		OkHttpClient http = new OkHttpClient.Builder()
			.addInterceptor(chain -> answer(chain.request()))
			.build();
		return Guice.createInjector(binder ->
		{
			binder.bind(OkHttpClient.class).toInstance(http);
			binder.bind(Gson.class).toInstance(new Gson());
		}).getInstance(HiscoreClient.class);
	}

	Response answer(Request request) throws IOException
	{
		String player = Objects.requireNonNull(request.url().queryParameter("player")).toLowerCase();
		requests.add(player);
		times.add(scheduler.now);
		endpoints.add(Arrays.stream(HiscoreEndpoint.values())
			.filter(endpoint -> endpoint.getHiscoreURL().encodedPath().equals(request.url().encodedPath()))
			.findFirst().orElseThrow());
		scheduler.sleep(delay);

		String file = answers.get(player);
		Response.Builder response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1);
		int failing = failures.getOrDefault(player, 0);
		if (failing > 0)
		{
			failures.put(player, failing - 1);
			return response.code(502).message("Bad Gateway").body(ResponseBody.create(null, "")).build();
		}
		if (made.containsKey(player))
		{
			return response.code(200).message("OK").body(ResponseBody.create(MediaType.get("application/json"), made.get(player).get())).build();
		}
		if (file == null)
		{
			return response.code(404).message("Not Found").body(ResponseBody.create(null, "")).build();
		}
		try (InputStream in = Objects.requireNonNull(Hiscores.class.getResourceAsStream(file)))
		{
			byte[] body = in.readAllBytes();
			return response.code(200).message("OK").body(ResponseBody.create(MediaType.get("application/json"), body)).build();
		}
	}
}
