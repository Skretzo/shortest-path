package shortestpath.widgets;

import java.util.*;

import javax.inject.*;

import lombok.RequiredArgsConstructor;

import net.runelite.api.Client;
import net.runelite.api.widgets.Widget;

/**
 * Owns the plugin's widget access and traversal: the {@code getWidget}
 * reads, their null guards, and the dynamic-children walks behind one
 * client-thread boundary. Consumers receive ordered raw texts — menu-row
 * identification, keyed-row semantics, and slot naming stay in the
 * domain services; nothing here parses a game string.
 * <p>
 * Thread contract: widget reads are only valid on the client thread.
 * Every primitive reads through {@link #widget(int)}, which throws
 * {@link IllegalStateException} off the client thread — an off-thread
 * scrape previously raced the client, so it fails loudly instead.
 * <p>
 * This package is a leaf: nothing here may reference the plugin type.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class GameWidgets
{
	private final Client client;

	/**
	 * Ordered texts of a packed widget's dynamic children — a missing
	 * widget or missing children yield an empty list. The order is the menu
	 * order; positional consumers (first-row sentinels) depend on it
	 * staying verbatim.
	 */
	public List<String> childTexts(int packedId)
	{
		List<String> texts = selfAndChildTexts(packedId);
		return texts.isEmpty() ? texts : texts.subList(1, texts.size());
	}

	/**
	 * The container's own text first, then its ordered dynamic-children
	 * texts — the keyed-row shape the nexus dialog presents. A missing
	 * widget yields an empty list; a null child slot or null text keeps
	 * its index as a null element so keyed rows do not shift.
	 */
	public List<String> selfAndChildTexts(int packedId)
	{
		Widget widget = widget(packedId);
		if (widget == null)
		{
			return List.of();
		}
		List<String> texts = new ArrayList<>();
		texts.add(widget.getText());
		Widget[] children = widget.getDynamicChildren();
		if (children != null)
		{
			for (Widget child : children)
			{
				texts.add(child == null ? null : child.getText());
			}
		}
		return texts;
	}

	/**
	 * Whether the packed widget exists — the dialog-open read.
	 */
	public boolean isWidgetOpen(int packedId)
	{
		return widget(packedId) != null;
	}

	private Widget widget(int packedId)
	{
		if (!Thread.currentThread().equals(client.getClientThread()))
		{
			throw new IllegalStateException(
				"Widget reads must run on the client thread; route the caller through the client thread");
		}
		return client.getWidget(packedId);
	}
}
