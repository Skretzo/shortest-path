package shortestpath;

import java.awt.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.components.DimmableJPanel;
import lombok.*;

/**
 * One transport-family card in the sidebar panel: a 16px icon slot, the family
 * name, a chevron expander (only rendered once detail content exists) and the
 * family's master checkbox on the right edge. Detail rows live in an indented
 * well that is dimmed and disabled while the master is off.
 */
class TransportFamilyCard extends ExpandableSurface
{
	private static final int ICON_LABEL_GAP = 4;
	private static final int DETAIL_INDENT = ShortestPathPanel.CARD_ICON_SIZE + ICON_LABEL_GAP;

	private final ShortestPathPanel panel;
	@Getter(AccessLevel.PACKAGE) private final String keyName;
	// True when the card drops the collapsible chrome entirely — no
	// expander, no framed well, detail always expanded. A card that is a
	// section's only row (the house card) uses this so it reads like a
	// plain labelled group instead of a lone boxed expander.
	private final boolean flat;

	private final DimmableJPanel header;
	private final JPanel nameArea;
	private final JLabel iconLabel;
	@Getter private final JLabel nameLabel;
	private final JPanel headerControls;
	@Getter(AccessLevel.PACKAGE) private final JCheckBox masterControl;
	// Held while a config sync mirrors values into the controls, so the
	// programmatic selection changes do not write back to config.
	private final PanelRows.SyncGuard syncing = new PanelRows.SyncGuard();

	TransportFamilyCard(ShortestPathPanel panel, String keyName, String title, String description, Integer iconItemId,
		boolean flat)
	{
		// Indented under the icon column so detail rows line up with the name.
		super(new EmptyBorder(4, DETAIL_INDENT, 4, 0));
		this.panel = panel;
		this.keyName = keyName;
		this.flat = flat;

		setBackground(ColorScheme.DARKER_GRAY_COLOR);
		setBorder(new EmptyBorder(4, 8, 4, 8));

		header = new DimmableJPanel();
		header.setLayout(new BorderLayout());

		nameArea = new JPanel(new BorderLayout(ICON_LABEL_GAP, 0));
		nameArea.setOpaque(false);

		iconLabel = new JLabel();
		iconLabel.setPreferredSize(new Dimension(ShortestPathPanel.CARD_ICON_SIZE, ShortestPathPanel.CARD_ICON_SIZE));
		iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
		if (iconItemId != null)
		{
			panel.loadItemIcon(iconItemId, iconLabel);
		}
		nameArea.add(iconLabel, BorderLayout.WEST);

		nameLabel = new JLabel(ShortestPathPanel.html(title));
		nameLabel.setToolTipText(ShortestPathPanel.html(description));
		nameArea.add(nameLabel, BorderLayout.CENTER);
		header.add(nameArea, BorderLayout.CENTER);

		headerControls = new JPanel();
		headerControls.setOpaque(false);
		headerControls.setLayout(new BoxLayout(headerControls, BoxLayout.X_AXIS));

		masterControl = new JCheckBox();
		masterControl.setSelected(Boolean.TRUE.equals(panel.settings.configured(keyName)));
		masterControl.setToolTipText(ShortestPathPanel.html(description));
		masterControl.addActionListener(e ->
		{
			PanelRows.guardedWrite(syncing,
				() -> panel.settings.write(keyName, masterControl.isSelected()));
			applyEnabled(masterControl.isSelected());
		});
		headerControls.add(masterControl);
		header.add(headerControls, BorderLayout.EAST);
		add(header);

		add(detail);

		if (flat)
		{
			// No expandable chrome: the card and its rows sit transparent
			// on the section tone, and the detail stays expanded — no
			// expander ever installs, so the toggle paths no-op.
			setOpaque(false);
			header.setOpaque(false);
			detail.setOpaque(false);
			detail.setVisible(true);
		}
		else
		{
			// The shared expandable chrome: dark header bar over the
			// category-toned, orange-bordered detail well.
			ShortestPathPanel.styleExpandable(header, detail);
		}

		applyEnabled(isMasterOn());
		panel.registerConfigListener(keyName, this::syncFromConfig);
	}

	/**
	 * Adds a row to the detail well. The first detail row also installs the
	 * chevron expander and makes the header clickable — cards with no detail
	 * content never grow a dead expander, and flat cards never grow one at
	 * all.
	 */
	void addDetailRow(JComponent row)
	{
		detail.add(row);
		ShortestPathPanel.applyRowDisabledState(row, isMasterOn());
		if (expander == null && !flat)
		{
			expander = newExpander();
			expander.setPreferredSize(new Dimension(ShortestPathPanel.SECTION_TOGGLE_WIDTH, 0));
			expander.setBorder(new EmptyBorder(0, 0, 0, 5));
			headerControls.add(expander, 0);
			installExpandListener(header, nameArea, iconLabel, nameLabel);
		}
		detail.revalidate();
	}

	boolean isMasterOn()
	{
		return masterControl.isSelected();
	}

	/**
	 * Master-off interaction contract: the card stays visible and clickable,
	 * the name label drops to LIGHT_GRAY and the icon + every detail control is
	 * disabled. The master control itself always stays enabled.
	 */
	void applyEnabled(boolean enabled)
	{
		nameLabel.setForeground(enabled ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		iconLabel.setEnabled(enabled);
		ShortestPathPanel.applyRowDisabledState(detail, enabled);
	}

	/**
	 * Re-reads the configured master value and mirrors it into the master
	 * control + dim state. The {@link #syncing} guard stops the programmatic
	 * selection change from writing back to config.
	 */
	void syncFromConfig()
	{
		PanelRows.resync(syncing,
			() -> masterControl.setSelected(Boolean.TRUE.equals(panel.settings.configured(keyName))),
			() -> applyEnabled(isMasterOn()));
	}

}
