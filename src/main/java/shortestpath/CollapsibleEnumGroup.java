package shortestpath;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.*;
import lombok.*;

/**
 * One collapsible bucket inside a {@code Set<Enum>} config sub-list: a
 * header row (chevron + group name + a live "n/total" selected count) over
 * a detail well holding one {@link JCheckBox} per member. Collapsed by
 * default; clicking the header toggles it.
 *
 * <p>Member read/write rides the exact mechanics the flat sub-list used:
 * checked state mirrors {@code currentSet(keyName)}, a toggle writes a
 * mutated {@link EnumSet} copy through {@link ShortestPathPanel#write}. Grouping
 * is display structure only — the config key, type and persistence are
 * untouched.</p>
 */
class CollapsibleEnumGroup<E extends Enum<E>> extends ExpandableSurface
{
	private final Map<E, JCheckBox> boxes = new LinkedHashMap<>();

	private final JPanel header;
	@Getter private final JLabel nameLabel;
	@Getter(AccessLevel.PACKAGE) private final JLabel countLabel;

	CollapsibleEnumGroup(ShortestPathPanel panel, String keyName, Class<E> type,
		String groupLabel, List<E> members, String description)
	{
		super(new EmptyBorder(0, ShortestPathPanel.SUB_LIST_INDENT, 4, 0));

		setOpaque(false);

		header = new JPanel(new BorderLayout());

		expander = newExpander();
		expander.setPreferredSize(new Dimension(ShortestPathPanel.SECTION_TOGGLE_WIDTH, 0));
		expander.setBorder(new EmptyBorder(0, 0, 0, 5));
		header.add(expander, BorderLayout.WEST);

		nameLabel = new JLabel(ShortestPathPanel.html(groupLabel));
		nameLabel.setToolTipText(ShortestPathPanel.html(description));
		header.add(nameLabel, BorderLayout.CENTER);

		countLabel = new JLabel();
		countLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		countLabel.setFont(FontManager.getRunescapeSmallFont());
		header.add(countLabel, BorderLayout.EAST);
		add(header);

		add(detail);

		// The shared expandable chrome: dark header bar over the
		// category-toned, orange-bordered detail well.
		ShortestPathPanel.styleExpandable(header, detail);

		for (E member : members)
		{
			JCheckBox checkBox = new JCheckBox(ShortestPathPanel.html(member.toString()));
			checkBox.setToolTipText(ShortestPathPanel.html(description));
			checkBox.addActionListener(e ->
			{
				Set<E> updated = panel.currentSet(keyName, type);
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
			Set<E> selected = panel.currentSet(keyName, type);
			boxes.forEach((member, box) -> box.setSelected(selected.contains(member)));
			selected.retainAll(members);
			countLabel.setText(selected.size() + "/" + members.size());
		}, keyName);
		installExpandListener(header, nameLabel, countLabel);
	}

	/**
	 * Whether {@code query} (already lowercased) hits a member label —
	 * the nested expansion hook {@link CategoryPanel#applyQuery} runs so
	 * a member-name query opens a group stacked inside a card's detail
	 * well the same way it opens a free-standing one.
	 */
	boolean matchesMember(String query)
	{
		return boxes.keySet().stream().anyMatch(member -> member.toString().toLowerCase(Locale.ROOT).contains(query));
	}
}
