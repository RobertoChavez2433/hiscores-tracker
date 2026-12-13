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
		return isXp(skill) ? entry.getExperience() : entry.getLevel();
	}

	private static boolean isXp(HiscoreSkill skill)
	{
		HiscoreSkillType type = skill.getType();
		return type == HiscoreSkillType.SKILL || type == HiscoreSkillType.OVERALL;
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

	/**
	 * The gain of each entry since the base, in XP or score. Only entries that changed are in it.
	 * A boss, a clue or an activity that the base did not rank counts from zero, because the
	 * hiscores rank it from a few kills. A skill that the base did not rank is left out, because
	 * its XP then was unknown and could be large.
	 */
	Map<HiscoreSkill, Long> minus(Snapshot base)
	{
		EnumMap<HiscoreSkill, Long> gains = new EnumMap<>(HiscoreSkill.class);
		entries.forEach((skill, entry) ->
		{
			Skill old = base.entries.get(skill);
			if (old == null && isXp(skill))
			{
				return;
			}
			long gain = value(skill, entry) - (old == null ? 0 : value(skill, old));
			if (gain != 0)
			{
				gains.put(skill, gain);
			}
		});
		return Collections.unmodifiableMap(gains);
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
