package shortestpath;

import java.awt.BorderLayout;
import java.util.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import lombok.Getter;

/**
 * One collapsible bucket inside a {@code Set<Enum>} config sub-list: a
 * header row (chevron + group name + a live "n/total" selected count) over
 * a detail well holding one {@link JCheckBox} per member. Collapsed by
 * default; clicking the header toggles it.
 *
 * <p>Member read/write rides the exact mechanics the flat sub-list used:
 * checked state mirrors the stored set, a toggle writes a mutated copy
 * through {@link ShortestPathPanel#write}. Grouping
 * is display structure only — the config key, type and persistence are
 * untouched.</p>
 */
class CollapsibleEnumGroup extends ExpandableSurface
{
	private final Map<Enum<?>, JCheckBox> boxes = new LinkedHashMap<>();
	@Getter
	private final JLabel countLabel = ShortestPathPanel.smallLabel("");

	CollapsibleEnumGroup(ShortestPathPanel panel, String keyName, String groupLabel,
		List<? extends Enum<?>> members, String description)
	{
		super(new EmptyBorder(0, 16, 4, 0));

		setOpaque(false);

		header.add(newExpander(countLabel), BorderLayout.WEST);
		expander.setBorder(new EmptyBorder(0, 0, 0, 5));
		nameLabel.setText(ShortestPathPanel.html(groupLabel));
		nameLabel.setToolTipText(ShortestPathPanel.html(description));
		header.add(countLabel, BorderLayout.EAST);

		for (Enum<?> member : members)
		{
			JCheckBox checkBox = new JCheckBox(ShortestPathPanel.html(member.toString()));
			checkBox.setToolTipText(ShortestPathPanel.html(description));
			checkBox.addActionListener(e ->
			{
				// A tree set keeps the constants in their declared order, which is the order they are stored in.
				Set<Enum<?>> updated = new TreeSet<>(panel.settings.<Set<Enum<?>>>configured(keyName));
				if (checkBox.isSelected())
				{
					updated.add(member);
				}
				else
				{
					updated.remove(member);
				}
				panel.write(keyName, updated);
			});
			boxes.put(member, checkBox);
			detail.add(checkBox);
		}

		panel.bind(() ->
		{
			Set<Enum<?>> selected = panel.settings.configured(keyName);
			boxes.forEach((member, box) -> box.setSelected(selected.contains(member)));
			countLabel.setText(members.stream().filter(selected::contains).count() + "/" + members.size());
		}, keyName);
	}

	/** Whether {@code query} (already lowercased) hits a member label. */
	boolean matchesMember(String query)
	{
		return boxes.keySet().stream().anyMatch(member -> ShortestPathPanel.searchable(member.toString()).contains(query));
	}
}
