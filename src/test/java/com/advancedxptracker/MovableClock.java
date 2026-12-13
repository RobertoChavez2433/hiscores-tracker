package com.advancedxptracker;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock that a test sets by hand, in UTC. */
final class MovableClock extends Clock
{
	private Instant now;

	MovableClock(String now)
	{
		set(now);
	}

	void set(String now)
	{
		this.now = Instant.parse(now);
	}

	@Override
	public ZoneId getZone()
	{
		return ZoneOffset.UTC;
	}

	@Override
	public Clock withZone(ZoneId zone)
	{
		return this;
	}

	@Override
	public Instant instant()
	{
		return now;
	}
}
