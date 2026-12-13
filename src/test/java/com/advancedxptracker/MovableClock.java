package com.advancedxptracker;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/** A clock in UTC that a test sets by hand, or that reads the time from elsewhere. */
final class MovableClock extends Clock
{
	private Supplier<Instant> now;

	MovableClock(String now)
	{
		set(now);
	}

	MovableClock(Supplier<Instant> now)
	{
		this.now = now;
	}

	void set(String now)
	{
		Instant instant = Instant.parse(now);
		this.now = () -> instant;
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
		return now.get();
	}
}
