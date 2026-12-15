package com.advancedxptracker;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/** A clock, in UTC unless a zone is given, that a test sets by hand, or that reads the time from elsewhere. */
final class MovableClock extends Clock
{
	private Supplier<Instant> now;
	private ZoneId zone = ZoneOffset.UTC;

	MovableClock(String now)
	{
		set(now);
	}

	MovableClock(String now, ZoneId zone)
	{
		set(now);
		this.zone = zone;
	}

	MovableClock(Supplier<Instant> now)
	{
		this.now = now;
	}

	MovableClock(Supplier<Instant> now, ZoneId zone)
	{
		this.now = now;
		this.zone = zone;
	}

	void set(String now)
	{
		Instant instant = Instant.parse(now);
		this.now = () -> instant;
	}

	@Override
	public ZoneId getZone()
	{
		return zone;
	}

	@Override
	public Clock withZone(ZoneId zone)
	{
		return this;
	}

	@Override
	public Instant instant()
	{
		return now.get();
	}
}
