package shortestpath;

import javax.swing.JScrollPane;
import javax.swing.border.Border;
import net.runelite.client.ui.*;

/**
 * A column of rows inside its own scroll pane: RuneLite's wrapped
 * {@link PluginPanel}, which pins the column to the 225px viewport so wide
 * content shrinks instead of lying under the vertical scrollbar. This is the
 * only width contract in the panel tree — children must never re-pin a width.
 */
class FixedWidthPanel extends PluginPanel
{
	FixedWidthPanel(Border border)
	{
		setLayout(new DynamicGridLayout(0, 1, 0, 5));
		setBorder(border);
	}

	JScrollPane scrollView()
	{
		return getScrollPane();
	}
}
