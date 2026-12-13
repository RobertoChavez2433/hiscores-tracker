package com.advancedxptracker;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A scheduler on the thread of the test, with a clock that moves only when the test runs it.
 * Tasks run in order of time, then in the order they were given. Another thread, such as the
 * client thread of a panel, can give a task while the test runs it.
 */
final class ManualScheduler extends AbstractExecutorService implements ScheduledExecutorService
{
	final PriorityBlockingQueue<Task> tasks = new PriorityBlockingQueue<>();
	volatile long now;
	final AtomicLong given = new AtomicLong();

	/** Runs every task that is due within the duration, then moves the clock to its end, or past it when a task slept. */
	void runFor(Duration duration)
	{
		long end = now + duration.toMillis();
		while (!tasks.isEmpty() && tasks.peek().time <= end)
		{
			Task task = tasks.poll();
			now = Math.max(now, task.time);
			task.run();
		}
		now = Math.max(now, end);
	}

	/** A clock that reads the time of this scheduler. */
	Clock clock()
	{
		Instant start = Instant.parse("2026-12-12T10:00:00Z");
		return new MovableClock(() -> start.plusMillis(now));
	}

	/** Runs every task, and leaves the clock at the last of them. */
	void runAll()
	{
		while (!tasks.isEmpty())
		{
			runFor(Duration.ofMillis(Math.max(0, tasks.peek().time - now)));
		}
	}

	/** A task that blocks for a time, such as a slow answer, moves the clock. */
	void sleep(Duration duration)
	{
		now += duration.toMillis();
	}

	@Override
	public void execute(Runnable command)
	{
		schedule(command, 0, TimeUnit.MILLISECONDS);
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit)
	{
		Task task = new Task(command, now + unit.toMillis(delay), given.getAndIncrement());
		tasks.add(task);
		return task;
	}

	@Override
	public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit)
	{
		throw new UnsupportedOperationException();
	}

	@Override
	public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit)
	{
		throw new UnsupportedOperationException();
	}

	@Override
	public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit)
	{
		throw new UnsupportedOperationException();
	}

	@Override
	public void shutdown()
	{
	}

	@Override
	public List<Runnable> shutdownNow()
	{
		return Collections.emptyList();
	}

	@Override
	public boolean isShutdown()
	{
		return false;
	}

	@Override
	public boolean isTerminated()
	{
		return false;
	}

	@Override
	public boolean awaitTermination(long timeout, TimeUnit unit)
	{
		return true;
	}

	private final class Task implements ScheduledFuture<Object>, Runnable
	{
		private final Runnable command;
		private final long time;
		private final long order;
		private boolean cancelled;

		private Task(Runnable command, long time, long order)
		{
			this.command = command;
			this.time = time;
			this.order = order;
		}

		@Override
		public void run()
		{
			if (!cancelled)
			{
				command.run();
			}
		}

		@Override
		public long getDelay(TimeUnit unit)
		{
			return unit.convert(time - now, TimeUnit.MILLISECONDS);
		}

		@Override
		public int compareTo(Delayed other)
		{
			Task task = (Task) other;
			return time != task.time ? Long.compare(time, task.time) : Long.compare(order, task.order);
		}

		@Override
		public boolean cancel(boolean mayInterruptIfRunning)
		{
			cancelled = tasks.remove(this);
			return cancelled;
		}

		@Override
		public boolean isCancelled()
		{
			return cancelled;
		}

		@Override
		public boolean isDone()
		{
			return cancelled || !tasks.contains(this);
		}

		@Override
		public Object get()
		{
			return null;
		}

		@Override
		public Object get(long timeout, TimeUnit unit)
		{
			return null;
		}
	}
}
