package com.advancedxptracker;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import javax.annotation.Nullable;
import net.runelite.client.hiscore.HiscoreResult;
import net.runelite.client.hiscore.HiscoreSkill;
import net.runelite.client.hiscore.HiscoreSkillType;
import net.runelite.client.hiscore.Skill;

/**
 * The numbers of one player: rank, level and XP or score for each {@link HiscoreSkill}.
 * Entries that the hiscores do not rank are left out.
 */
final class Snapshot
{
	static final Snapshot EMPTY = new Snapshot(Collections.emptyMap());

	private final Map<HiscoreSkill, Skill> entries;

	Snapshot(Map<HiscoreSkill, Skill> entries)
	{
		EnumMap<HiscoreSkill, Skill> kept = new EnumMap<>(HiscoreSkill.class);
		entries.forEach((skill, entry) ->
		{
			if (entry.getRank() > 0 || value(skill, entry) > 0)
			{
				kept.put(skill, entry);
			}
		});
		this.entries = Collections.unmodifiableMap(kept);
	}

	static Snapshot of(HiscoreResult result)
	{
		return new Snapshot(result.getSkills());
	}

	/** The XP of a skill, or the score of a boss or an activity, which RuneLite keeps in the level. */
	static long value(HiscoreSkill skill, Skill entry)
	{
		HiscoreSkillType type = skill.getType();
		return type == HiscoreSkillType.SKILL || type == HiscoreSkillType.OVERALL ? entry.getExperience() : entry.getLevel();
	}

	@Nullable
	Skill get(HiscoreSkill skill)
	{
		return entries.get(skill);
	}

	Map<HiscoreSkill, Skill> entries()
	{
		return entries;
	}

	/** This snapshot with the entries of a newer one laid over it. An entry that the newer one lacks keeps its last value. */
	Snapshot updatedBy(Snapshot newer)
	{
		EnumMap<HiscoreSkill, Skill> merged = new EnumMap<>(HiscoreSkill.class);
		merged.putAll(entries);
		merged.putAll(newer.entries);
		return new Snapshot(merged);
	}

	/** The entries whose XP or score differs from the base, with their rank at this moment. */
	Snapshot changesFrom(Snapshot base)
	{
		EnumMap<HiscoreSkill, Skill> changed = new EnumMap<>(HiscoreSkill.class);
		entries.forEach((skill, entry) ->
		{
			Skill old = base.entries.get(skill);
			if (old == null || value(skill, old) != value(skill, entry))
			{
				changed.put(skill, entry);
			}
		});
		return new Snapshot(changed);
	}

	/** This snapshot with the given ranks, and no rank for an entry that they lack. */
	Snapshot withRanks(Map<HiscoreSkill, Integer> ranks)
	{
		EnumMap<HiscoreSkill, Skill> ranked = new EnumMap<>(HiscoreSkill.class);
		entries.forEach((skill, entry) -> ranked.put(skill, new Skill(ranks.getOrDefault(skill, -1), entry.getLevel(), entry.getExperience())));
		return new Snapshot(ranked);
	}

	boolean isEmpty()
	{
		return entries.isEmpty();
	}

	@Override
	public boolean equals(Object other)
	{
		return other instanceof Snapshot && entries.equals(((Snapshot) other).entries);
	}

	@Override
	public int hashCode()
	{
		return entries.hashCode();
	}
}
