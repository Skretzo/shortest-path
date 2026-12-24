package shortestpath;

import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.border.*;
import lombok.Getter;
import net.runelite.client.ui.*;
import net.runelite.client.util.SwingUtil;

/**
 * The header-over-collapsible-detail-well contract every expandable
 * sidebar surface shares — transport family cards, restriction rows and
 * collapsible enum groups: an opaque dark {@link #header} bar holding the
 * {@link #nameLabel}, over a {@link #detail} well that starts hidden,
 * keeps the category tone and continues the header's dark tone as a frame
 * on its three other edges. A chevron {@link #expander} toggles the well.
 *
 * <p>Search opens a collapsed surface when the query matches a detail
 * label rather than the surface's own name; clearing the query restores
 * the user-collapsed state, while a manual toggle marks the state
 * user-owned and exempt from collapse.</p>
 *
 * <p>Subclasses add their own parts to the header and call
 * {@link #newExpander} when detail content exists. A surface without an
 * expander never opens or closes.</p>
 */
class ExpandableSurface extends JPanel
{
	final JPanel header = new JPanel(new BorderLayout());
	final JPanel detail = new JPanel(new DynamicGridLayout(0, 1, 0, 4));
	@Getter
	final JLabel nameLabel = new JLabel();
	JButton expander;
	@Getter
	private boolean detailOpen;
	private boolean searchExpanded;
	private boolean detailBuilt;

	ExpandableSurface(Border detailBorder)
	{
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		header.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		header.add(nameLabel, BorderLayout.CENTER);
		add(header);
		detail.setBackground(ColorScheme.DARK_GRAY_COLOR);
		detail.setBorder(new CompoundBorder(new MatteBorder(0, 3, 3, 3, ColorScheme.DARKER_GRAY_COLOR), detailBorder));
		detail.setVisible(false);
		add(detail);
	}

	/**
	 * The chevron button, for the subclass to place. Clicking the header,
	 * the name or {@code label} toggles the detail too: Swing never
	 * forwards child mouse events to the parent, so each one needs the
	 * listener. A disabled expander keeps the detail shut.
	 */
	JButton newExpander(JLabel label)
	{
		expander = new JButton(ShortestPathPanel.SECTION_EXPAND_ICON);
		expander.setToolTipText("Expand");
		SwingUtil.removeButtonDecorations(expander);
		expander.setPreferredSize(new Dimension(18, 0));
		expander.addActionListener(e -> setDetailOpen(!detailOpen));
		// If the lock lands while the detail is open, collapse it so it cannot
		// be stuck open behind a disabled chevron.
		expander.addPropertyChangeListener("enabled", e ->
		{
			if (!expander.isEnabled() && detailOpen)
			{
				setDetailOpen(false);
			}
		});
		MouseAdapter toggle = new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				if (expander.isEnabled())
				{
					setDetailOpen(!detailOpen);
				}
			}
		};
		header.addMouseListener(toggle);
		nameLabel.addMouseListener(toggle);
		label.addMouseListener(toggle);
		return expander;
	}

	/**
	 * Manual toggle: counts as user intent, so search no longer owns the
	 * expansion state of this surface.
	 */
	void setDetailOpen(boolean open)
	{
		if (expander == null)
		{
			return;
		}
		searchExpanded = false;
		if (open && !detailBuilt)
		{
			detailBuilt = true;
			buildDetail();
		}
		detailOpen = open;
		expander.setIcon(open ? ShortestPathPanel.SECTION_RETRACT_ICON : ShortestPathPanel.SECTION_EXPAND_ICON);
		expander.setToolTipText(open ? "Retract" : "Expand");
		detail.setVisible(open);
		revalidate();
		repaint();
	}

	/**
	 * Opens the detail when a query hits something in it, so the matched
	 * control is visible; an empty query shuts what search itself opened.
	 */
	void applyQuery(String query, boolean detailHit)
	{
		if (query.isEmpty() && searchExpanded)
		{
			setDetailOpen(false);
		}
		if (!query.isEmpty() && detailHit && !detailOpen)
		{
			setDetailOpen(true);
			searchExpanded = true;
		}
	}

	/** Shows an on or off state: the name's tone, and the icon and every detail control enabled or not. */
	void applyEnabled(JLabel icon, boolean enabled)
	{
		nameLabel.setForeground(enabled ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		icon.setEnabled(enabled);
		ShortestPathPanel.applyRowDisabledState(detail, enabled);
	}

	/**
	 * Fills {@link #detail} the first time it opens. Surfaces whose detail is cheap build it up
	 * front and leave this empty; a costly detail that usually stays shut is built here instead.
	 */
	void buildDetail()
	{
	}
}
