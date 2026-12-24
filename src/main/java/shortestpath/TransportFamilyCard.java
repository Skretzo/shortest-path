package shortestpath;

import java.awt.BorderLayout;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import lombok.Getter;
import net.runelite.client.ui.ColorScheme;

/**
 * One transport-family card in the sidebar panel: a 16px icon slot, the family
 * name, a chevron expander (only rendered once detail content exists) and the
 * family's master checkbox on the right edge. Detail rows live in an indented
 * well that is dimmed and disabled while the master is off.
 */
class TransportFamilyCard extends ExpandableSurface
{
	@Getter
	private final String keyName;
	@Getter
	private final JCheckBox masterControl = new JCheckBox();

	/**
	 * {@code flat} drops the collapsible chrome entirely — no expander, no
	 * framed well, detail always expanded. A card that is a section's only
	 * row (the house card) uses this so it reads like a plain labelled group
	 * instead of a lone boxed expander.
	 */
	TransportFamilyCard(ShortestPathPanel panel, String keyName, String title, String description, int iconItemId,
		boolean flat, List<ShortestPathPanel.SearchRow> rows)
	{
		super(ShortestPathPanel.DETAIL_BORDER);
		this.keyName = keyName;

		setBackground(ColorScheme.DARKER_GRAY_COLOR);
		setBorder(new EmptyBorder(4, 8, 4, 8));

		JLabel iconLabel = panel.iconLabel(iconItemId);
		header.add(iconLabel, BorderLayout.WEST);
		nameLabel.setText(ShortestPathPanel.html(title));
		nameLabel.setToolTipText(ShortestPathPanel.html(description));

		Box controls = Box.createHorizontalBox();
		rows.forEach(row -> detail.add(row.component));
		if (flat)
		{
			setOpaque(false);
			header.setOpaque(false);
			detail.setOpaque(false);
			detail.setBorder(ShortestPathPanel.DETAIL_BORDER);
			detail.setVisible(true);
		}
		else if (!rows.isEmpty())
		{
			controls.add(newExpander(iconLabel));
			expander.setBorder(new EmptyBorder(0, 0, 0, 5));
		}

		masterControl.setToolTipText(ShortestPathPanel.html(description));
		masterControl.addActionListener(e -> panel.write(keyName, masterControl.isSelected()));
		controls.add(masterControl);
		header.add(controls, BorderLayout.EAST);

		panel.bind(() ->
		{
			masterControl.setSelected(panel.settings.configured(keyName));
			applyEnabled(iconLabel, masterControl.isSelected());
		}, keyName);
	}
}
