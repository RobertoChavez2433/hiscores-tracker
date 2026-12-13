package com.advancedxptracker;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(AdvancedXpTrackerConfig.GROUP)
public interface AdvancedXpTrackerConfig extends Config
{
	String GROUP = "advancedxptracker";

	@ConfigItem(
		keyName = "trackGroupIronman",
		name = "Track my group",
		description = "Track the members of your group ironman. A member who leaves the group is removed, with their history, unless you added them yourself.",
		position = 0
	)
	default boolean trackGroupIronman()
	{
		return false;
	}

	@ConfigItem(
		keyName = "summaryFolded",
		name = "",
		description = "",
		hidden = true
	)
	default boolean summaryFolded()
	{
		return false;
	}

	@ConfigItem(
		keyName = "summaryFolded",
		name = "",
		description = "",
		hidden = true
	)
	void summaryFolded(boolean folded);
}
