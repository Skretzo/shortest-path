package shortestpath;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.ui.*;
import net.runelite.client.ui.components.shadowlabel.JShadowedLabel;
import shortestpath.items.OwnedItems;
import shortestpath.requirement.TeleportRestriction;
import shortestpath.settings.*;

/**
 * The Teleport Restrictions checklist: one row per {@link TeleportRestriction.Family}
 * with an icon, name, allow-checkbox and a chevron expander revealing the
 * per-family "min. tiles saved" override. Checked means routable; unchecking
 * writes every member id to the {@code blockedTeleportItems} CSV, checking
 * removes them, and a spinner value &gt; 0 writes {@code id:N} threshold
 * overrides for all member ids.
 *
 * <p>
 * The panel filters itself in {@link #applyFilter(String)} — the owning
 * {@link ShortestPathPanel} treats it as one searchable row and delegates the
 * per-family matching here so a member-label hit can force its row open.
 * Container reads for the Owned filter run on the client thread via
 * {@link ClientThread#invokeLater}, at most once per tick and only while the
 * Owned list is showing; the Swing rebuild hops back to the EDT only when the
 * set of owned families changes.
 * </p>
 */
class RestrictionListPanel extends JPanel
{
	private final ShortestPathPanel panel;
	// The owning category's match text (lowercased name + aliases) — the
	// items-disabled hint treats a query that hits it as a name match, so
	// a category rename cannot silently drop the hint's search surface.
	private final String categoryMatchText;

	private final List<RestrictionRow> rows = new ArrayList<>();
	private final Set<Integer> blocked = new HashSet<>();
	private final Map<Integer, Integer> thresholds = new HashMap<>();
	// rep (displayItemId) -> blocked option destinations, parsed from and
	// serialized to rep@dest records in the same blockedTeleportItems CSV.
	private final Map<Integer, Set<Integer>> optionBlocks = new HashMap<>();
	private Set<Integer> ownedFamilies = Collections.emptySet();

	private final JComponent disabledHint;
	private final JComponent ownedEmpty;
	private final JPanel footer;

	/** Whether teleport items are off: both panel switches (items, tablets) are off, or the mode is None. */
	boolean itemsDisabled;
	private boolean ownedOnly;
	private volatile boolean ownedRefreshEnabled;
	// Set while an ownership read is queued, so a burst of container events
	// in one tick (a bank open changes BANK, INV and WORN) reads them once.
	private final AtomicBoolean ownedReadQueued = new AtomicBoolean();
	private String lastQuery = "";

	RestrictionListPanel(ShortestPathPanel panel, String categoryMatchText)
	{
		this.panel = panel;
		this.categoryMatchText = categoryMatchText;

		setLayout(new DynamicGridLayout(0, 1, 0, 3));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		loadModel();

		// checklistFamilies adds the code-defined fairy-staff family to the
		// generated map — the injected ring requirement is restrictable like
		// an item family's ids but no TSV row owns it.
		for (TeleportRestriction.Family family : TeleportRestriction.checklistFamilies())
		{
			rows.add(new RestrictionRow(family));
		}

		// HTML wrapping makes the label word-wrap at column width — plain
		// text renders as a single clipped line.
		disabledHint = hintLabel(ShortestPathPanel.html(
			ShortestPathPanel.RESTRICTIONS_DISABLED_HINT));
		ownedEmpty = hintLabel(ShortestPathPanel.html(
			ShortestPathPanel.OWNED_EMPTY_LINE_1 + "<br>" + ShortestPathPanel.OWNED_EMPTY_LINE_2));

		footer = new JPanel(new BorderLayout());
		footer.setOpaque(false);
		footer.setBorder(new EmptyBorder(8, 0, 4, 0));
		JButton reset = new JButton("Reset Restrictions");
		reset.addActionListener(e -> confirmReset());
		footer.add(reset, BorderLayout.CENTER);

		// External edits to a key rebuild the checklist state in place.
		panel.bind(this::syncFromConfig, "blockedTeleportItems", "useTeleportationItems",
			"teleportationItemsEnabled", "useTeleportationTablets");

		addHierarchyListener(event ->
		{
			if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0)
			{
				updateOwnedRefresh();
			}
		});
	}

	/**
	 * Rebuilds the visible row set for {@code query}. Returns false when the
	 * query matches nothing and the section should drop out of the layout —
	 * except for the owned-filter empty state, which renders pinned copy
	 * inside the section rather than collapsing it.
	 */
	boolean applyFilter(String query)
	{
		lastQuery = query;
		removeAll();

		if (itemsDisabled)
		{
			// The hint still honours the search filter: a non-matching query
			// drops the section like every other, while a category-name hit
			// keeps it.
			if (categoryMatchText.contains(query))
			{
				add(disabledHint);
			}
		}
		else
		{
			for (RestrictionRow row : rows)
			{
				boolean shown = row.searchText.contains(query)
					&& (!ownedOnly || ownedFamilies.contains(row.family.displayItemId()));
				if (shown)
				{
					add(row);
				}
				// A hit on a member label rather than the family name
				// opens the row detail so the matched item is visible.
				row.applyQuery(query, shown && !row.nameLower.contains(query));
			}

			if (getComponentCount() > 0)
			{
				add(footer);
			}
			else if (query.isEmpty() && ownedOnly)
			{
				add(ownedEmpty);
			}
		}

		revalidate();
		repaint();
		return getComponentCount() > 0;
	}

	/**
	 * Every destination the option of {@code canonicalDest} covers for the family headed by
	 * {@code rep}. The engine expands any member destination to the full option
	 * ({@link TeleportRestriction#expandOptionDests}), so a record naming a non-canonical member —
	 * a hand edit, or a TSV reorder that changed which destination is first-seen — blocks the
	 * option, and the checkbox renders and clears it the same way.
	 */
	private static Set<Integer> optionGroup(int rep, int canonicalDest)
	{
		return TeleportRestriction.optionExpansionIndex().getOrDefault(rep, Map.of())
			.getOrDefault(canonicalDest, Set.of(canonicalDest));
	}

	private boolean isOptionBlocked(int rep, int canonicalDest)
	{
		return !Collections.disjoint(optionGroup(rep, canonicalDest), optionBlocks.getOrDefault(rep, Set.of()));
	}

	/**
	 * The number of active restriction records — bare blocked ids,
	 * {@code id:N} threshold overrides and {@code rep@dest} option blocks
	 * alike — the "N restricted" status the home tile shows. All three
	 * kinds suppress routes, so a CSV holding only option blocks or
	 * thresholds must not read "All allowed".
	 */
	int restrictionCount()
	{
		return blocked.size() + thresholds.size() + optionBlocks.values().stream().mapToInt(Set::size).sum();
	}

	/**
	 * Display-only filter: with {@code ownedOnly} set, families with no member
	 * id found in inventory, equipment or bank drop out of the list. Routing
	 * semantics are untouched — the config CSV is never written here.
	 */
	void setOwnedOnly(boolean ownedOnly)
	{
		this.ownedOnly = ownedOnly;
		applyFilter(lastQuery);
		updateOwnedRefresh();
	}

	private void updateOwnedRefresh()
	{
		ownedRefreshEnabled = isShowing() && ownedOnly && !itemsDisabled;
		if (ownedRefreshEnabled)
		{
			refreshOwnedItems();
		}
	}

	/**
	 * Re-reads inventory, equipment and bank contents only while the Owned list is showing.
	 * The container reads run on the client thread, once per tick however many
	 * containers changed; the Swing rebuild hops back to the EDT, and only when
	 * the set of owned families changed. The bank contributes its live container while open
	 * plus the per-account last-seen snapshot the item-state service persists
	 * — bank items keep counting as owned once the bank is closed and across
	 * sessions, without any per-session open requirement.
	 */
	void refreshOwnedItems()
	{
		if (!ownedRefreshEnabled || !ownedReadQueued.compareAndSet(false, true))
		{
			return;
		}
		panel.clientThread.invokeLater(() ->
		{
			ownedReadQueued.set(false);
			if (!ownedRefreshEnabled)
			{
				return;
			}
			Map<Integer, Integer> owned = OwnedItems.collect(
				panel.client.getItemContainer(InventoryID.INV),
				panel.client.getItemContainer(InventoryID.WORN),
				panel.client.getItemContainer(InventoryID.BANK));
			// The last-seen snapshot may only add ids the live containers
			// lack — a stale extra id keeps its family listed, which is
			// exactly the wanted behavior.
			owned.putAll(panel.itemState.lastSeenBank());
			Set<Integer> nextOwnedFamilies = new HashSet<>();
			for (RestrictionRow row : rows)
			{
				if (!Collections.disjoint(row.family.memberItemIds(), owned.keySet()))
				{
					nextOwnedFamilies.add(row.family.displayItemId());
				}
			}
			SwingUtilities.invokeLater(() ->
			{
				// Gear slots, quantities and variants do not change the visible families.
				if (!ownedRefreshEnabled || ownedFamilies.equals(nextOwnedFamilies))
				{
					return;
				}
				ownedFamilies = nextOwnedFamilies;
				applyFilter(lastQuery);
			});
		});
	}

	/**
	 * Re-reads the hidden CSV key + the teleportation-items mode and mirrors
	 * them into every row.
	 */
	private void syncFromConfig()
	{
		loadModel();
		rows.forEach(RestrictionRow::syncFromModel);
		applyFilter(lastQuery);
		updateOwnedRefresh();
	}

	private void writeCsv()
	{
		// A family the master row has fully blocked (rep id in blocked)
		// never emits rep@dest records — stale records would resurface the
		// option blocks on unblock. Empty sets never serialize either.
		Map<Integer, Set<Integer>> serializableBlocks = new HashMap<>(optionBlocks);
		serializableBlocks.keySet().removeAll(blocked);
		panel.write("blockedTeleportItems",
			TeleportRestriction.toCsv(blocked, thresholds, serializableBlocks));
	}

	private void confirmReset()
	{
		int result = JOptionPane.showOptionDialog(this,
			"Remove all teleport restrictions? All blocked items will be re-enabled.",
			"Reset Restrictions",
			JOptionPane.YES_NO_OPTION,
			JOptionPane.WARNING_MESSAGE,
			null,
			new String[]{"Yes", "No"},
			"No");
		if (result == JOptionPane.YES_OPTION)
		{
			panel.write("blockedTeleportItems", "");
		}
	}

	private void loadModel()
	{
		blocked.clear();
		thresholds.clear();
		optionBlocks.clear();
		Settings settings = panel.settings;
		TeleportRestriction.parseBlocked(settings.configured("blockedTeleportItems"), blocked, thresholds, optionBlocks);
		itemsDisabled = !settings.<Boolean>configured("teleportationItemsEnabled")
			&& !settings.<Boolean>configured("useTeleportationTablets")
			|| TeleportationItem.NONE.equals(settings.configured("useTeleportationItems"));
	}

	private static JComponent hintLabel(String text)
	{
		JShadowedLabel label = new JShadowedLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		label.setHorizontalAlignment(SwingConstants.CENTER);
		label.setBorder(new EmptyBorder(8, 8, 8, 8));
		JPanel wrapper = new JPanel(new BorderLayout());
		wrapper.setOpaque(false);
		wrapper.add(label, BorderLayout.CENTER);
		return wrapper;
	}

	/**
	 * One family row: icon + name + allow checkbox + chevron expander on the
	 * header line, with the threshold spinner in the collapsible detail well.
	 */
	private final class RestrictionRow extends ExpandableSurface
	{
		final TeleportRestriction.Family family;
		final String nameLower;
		final String searchText;

		private final JLabel iconLabel;
		private final JCheckBox allow = new JCheckBox();
		private JSpinner thresholdSpinner;
		// canonical packedDest -> option checkbox, in the options map's
		// first-seen order — kept so syncFromModel can mirror external edits.
		private final Map<Integer, JCheckBox> optionBoxes = new LinkedHashMap<>();

		RestrictionRow(TeleportRestriction.Family family)
		{
			super(ShortestPathPanel.DETAIL_BORDER);
			this.family = family;
			this.nameLower = ShortestPathPanel.searchable(family.name());
			this.searchText = ShortestPathPanel.searchable(family.name(),
				String.join(" ", family.memberLabels().values()), String.join(" ", family.options().values()));

			setOpaque(false);
			setBorder(new EmptyBorder(4, 0, 4, 0));

			iconLabel = panel.iconLabel(family.displayItemId());
			header.add(iconLabel, BorderLayout.WEST);

			// The wrap makes long family names break onto a second line at
			// row width instead of clipping; Title Case matches the config
			// names (the raw name stays the search identity below).
			// The colour goes on before the text: an HTML label renders its text again on
			// every foreground change, so colouring it afterwards would render it twice.
			nameLabel.setForeground(isBlocked() ? ColorScheme.LIGHT_GRAY_COLOR : Color.WHITE);
			nameLabel.setText(ShortestPathPanel.html(ShortestPathPanel.titleCase(family.name())));
			// Clicking the label expands the row; the uncheck tooltip belongs
			// on the checkbox alone. The label tooltip carries the full family
			// name for names that clip at row width.
			nameLabel.setToolTipText(ShortestPathPanel.html(family.name()));
			nameLabel.setBorder(new EmptyBorder(0, 0, 0, 4));

			Box controls = Box.createHorizontalBox();
			controls.add(newExpander(iconLabel));
			allow.setToolTipText(ShortestPathPanel.html("Uncheck to never route via " + family.name()));
			allow.addActionListener(e ->
			{
				if (allow.isSelected())
				{
					blocked.removeAll(family.memberItemIds());
				}
				else
				{
					blocked.addAll(family.memberItemIds());
					// Blocking supersedes any per-item threshold override.
					thresholds.keySet().removeAll(family.memberItemIds());
				}
				writeCsv();
			});
			controls.add(allow);
			header.add(controls, BorderLayout.EAST);
		}

		/**
		 * The detail well (threshold spinner and option checkboxes), built the first time the
		 * row opens: most rows stay shut, and their spinners and option boxes were most of the
		 * panel's construction time.
		 */
		@Override
		void buildDetail()
		{
			JPanel thresholdRow = new JPanel(new BorderLayout());
			thresholdRow.setOpaque(false);
			JLabel thresholdLabel = new JLabel(ShortestPathPanel.html("Min. Tiles Saved"));
			thresholdLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			thresholdLabel.setFont(FontManager.getRunescapeSmallFont());
			String thresholdTooltip = "Tiles this teleport must save to be used. 0 uses the family threshold.";
			thresholdLabel.setToolTipText(ShortestPathPanel.html(thresholdTooltip));
			thresholdRow.add(thresholdLabel, BorderLayout.CENTER);

			thresholdSpinner = new JSpinner(new SpinnerNumberModel(
				Integer.valueOf(currentThreshold()), Integer.valueOf(0), null, Integer.valueOf(1)));
			((JSpinner.DefaultEditor) thresholdSpinner.getEditor()).getTextField()
				.setColumns(ShortestPathPanel.SPINNER_FIELD_WIDTH);
			thresholdSpinner.setToolTipText(ShortestPathPanel.html(thresholdTooltip));
			thresholdSpinner.addChangeListener(e ->
			{
				if (panel.mirroring)
				{
					return;
				}
				int value = (Integer) thresholdSpinner.getValue();
				thresholds.keySet().removeAll(family.memberItemIds());
				if (value > 0)
				{
					family.memberItemIds().forEach(id -> thresholds.put(id, value));
				}
				writeCsv();
			});
			thresholdRow.add(thresholdSpinner, BorderLayout.EAST);
			detail.add(thresholdRow);

			if (family.options().size() > 1)
			{
				buildOptionsBlock();
			}
			applyAllowedState(allow.isSelected());
		}

		/**
		 * The "Options:" section of the detail well: one checkbox per
		 * in-game teleport name (the option group's label), checked when
		 * the option is routable. Unchecking writes a {@code rep@dest}
		 * record keyed on the family's displayItemId and the option's
		 * canonical (first-seen) destination; re-checking removes it.
		 * The block lives inside the existing detail well — no new
		 * top-level rows, so collapsed families stay one line each.
		 */
		private void buildOptionsBlock()
		{
			JLabel optionsHeader = new JLabel("Options:");
			optionsHeader.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			optionsHeader.setFont(FontManager.getRunescapeSmallFont());
			detail.add(optionsHeader);

			int rep = family.displayItemId();
			family.options().forEach((dest, label) ->
			{
				JCheckBox optionBox = new JCheckBox(ShortestPathPanel.html(label));
				optionBox.setFont(FontManager.getRunescapeSmallFont());
				optionBox.setSelected(!isOptionBlocked(rep, dest));
				optionBox.addActionListener(e ->
				{
					Set<Integer> recorded = optionBlocks.computeIfAbsent(rep, k -> new HashSet<>());
					if (optionBox.isSelected())
					{
						recorded.removeAll(optionGroup(rep, dest));
					}
					else
					{
						recorded.add(dest);
					}
					writeCsv();
				});
				optionBoxes.put(dest, optionBox);
				detail.add(optionBox);
			});
		}

		/**
		 * The row counts as blocked when any member id is in the blocked set —
		 * a partially blocked CSV renders unchecked, and re-checking clears all
		 * member ids back to allowed.
		 */
		boolean isBlocked()
		{
			return !Collections.disjoint(family.memberItemIds(), blocked);
		}

		private int currentThreshold()
		{
			return family.memberItemIds().stream().mapToInt(id -> thresholds.getOrDefault(id, 0)).max().orElse(0);
		}

		/**
		 * Mirrors the blocked/threshold/option-block model into the
		 * controls.
		 */
		void syncFromModel()
		{
			boolean blockedNow = isBlocked();
			allow.setSelected(!blockedNow);
			if (thresholdSpinner != null)
			{
				thresholdSpinner.setValue(currentThreshold());
			}
			optionBoxes.forEach((dest, box) -> box.setSelected(!isOptionBlocked(family.displayItemId(), dest)));
			applyAllowedState(!blockedNow);
		}

		private void applyAllowedState(boolean allowed)
		{
			applyEnabled(iconLabel, allowed);
			expander.setEnabled(allowed);
		}
	}
}
