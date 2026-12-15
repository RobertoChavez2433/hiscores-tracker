package com.advancedxptracker;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import javax.swing.AbstractButton;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.PluginPanel;

/** Lays out, paints, reads and clicks a {@link TrackerPanel} with no window, for the tests. */
final class Panels
{
	static final int WIDTH = PluginPanel.PANEL_WIDTH + PluginPanel.SCROLLBAR_WIDTH;
	static final TrackerPanel.Icons GREY_SQUARES = (skill, label) ->
		label.setIcon(new ImageIcon(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)));

	private Panels()
	{
	}

	/** Lays the panel out at the width of the side panel and tall enough for all of it, then paints it. */
	static BufferedImage paint(TrackerPanel panel)
	{
		// With no window, validate does nothing, so a panel painted again is laid out again from scratch.
		invalidate(panel);
		panel.setSize(WIDTH, panel.getPreferredSize().height);
		layout(panel);
		BufferedImage image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		panel.printAll(graphics);
		graphics.dispose();
		return image;
	}

	private static void invalidate(Component component)
	{
		component.invalidate();
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				invalidate(child);
			}
		}
	}

	private static void layout(Component component)
	{
		if (component instanceof Container)
		{
			((Container) component).doLayout();
			for (Component child : ((Container) component).getComponents())
			{
				layout(child);
			}
		}
	}

	/** The component and all that it holds, without what is hidden. */
	static List<Component> all(Component component)
	{
		List<Component> all = new ArrayList<>();
		if (!component.isVisible())
		{
			return all;
		}
		all.add(component);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				all.addAll(all(child));
			}
		}
		return all;
	}

	@Nullable
	static String text(Component component)
	{
		return component instanceof JLabel ? ((JLabel) component).getText()
			: component instanceof AbstractButton ? ((AbstractButton) component).getText() : null;
	}

	/** The texts of the labels and buttons, in the order of the panel. */
	static List<String> texts(TrackerPanel panel)
	{
		return all(panel).stream().map(Panels::text).filter(text -> text != null && !text.isEmpty()).collect(Collectors.toList());
	}

	static Component reading(TrackerPanel panel, String text)
	{
		return all(panel).stream().filter(component -> text.equals(text(component))).findFirst()
			.orElseThrow(() -> new AssertionError("nothing reads " + text));
	}

	/** The days of the period on screen. */
	static String range(TrackerPanel panel)
	{
		return texts(panel).stream().filter(text -> text.equals("Today") || text.contains(" – ")).findFirst().orElse(null);
	}

	static AbstractButton button(TrackerPanel panel, String text)
	{
		return (AbstractButton) reading(panel, text);
	}

	static void click(TrackerPanel panel, String text) throws InterruptedException, InvocationTargetException
	{
		AbstractButton button = button(panel, text);
		SwingUtilities.invokeAndWait(button::doClick);
		settle();
	}

	/**
	 * Waits for what the panel handed to the client thread: a notice of the tracker, then the view
	 * that its load posts in a second turn.
	 */
	static void settle() throws InterruptedException, InvocationTargetException
	{
		SwingUtilities.invokeAndWait(() -> { });
		SwingUtilities.invokeAndWait(() -> { });
	}
}
