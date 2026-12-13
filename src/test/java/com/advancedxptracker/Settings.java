package com.advancedxptracker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The config keys of the plugin, in memory. */
final class Settings implements Tracker.Settings
{
	final Map<String, String> values = new LinkedHashMap<>();
	int writes;

	@Override
	public List<String> keys(String prefix)
	{
		List<String> keys = new ArrayList<>();
		values.keySet().stream().filter(key -> key.startsWith(prefix)).forEach(keys::add);
		return keys;
	}

	@Override
	public String get(String key)
	{
		return values.get(key);
	}

	@Override
	public void set(String key, String value)
	{
		writes++;
		values.put(key, value);
	}

	@Override
	public void unset(String key)
	{
		writes++;
		values.remove(key);
	}
}
