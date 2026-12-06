package shortestpath;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.*;
import net.runelite.client.ui.components.shadowlabel.JShadowedLabel;
import shortestpath.items.*;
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
	private static final int ICON_LABEL_GAP = 4;
	private static final int DETAIL_INDENT = ShortestPathPanel.CARD_ICON_SIZE + ICON_LABEL_GAP;
	private static final int SPINNER_FIELD_WIDTH = 6;
	private static final int EXPANDER_WIDTH = 18;

	private final ShortestPathPanel panel;
	private final Settings settings;
	private final Client client;
	private final ClientThread clientThread;
	private final ItemStateService itemState;
	// The owning category's match text (lowercased name + aliases) — the
	// items-disabled hint treats a query that hits it as a name match, so
	// a category rename cannot silently drop the hint's search surface.
	private final String categoryMatchText;

	private final List<TeleportRestriction.Family> families = TeleportRestriction.checklistFamilies();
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

	private boolean itemsDisabled;
	private boolean ownedOnly;
	private volatile boolean ownedRefreshEnabled;
	// Set while an ownership read is queued, so a burst of container events
	// in one tick (a bank open changes BANK, INV and WORN) reads them once.
	private final AtomicBoolean ownedReadQueued = new AtomicBoolean();
	private String lastQuery = "";
	// Set while a config sync mirrors the blocked/threshold model into the
	// controls, so the programmatic selection changes do not write back.
	private boolean syncing;

	RestrictionListPanel(ShortestPathPanel panel, Settings settings, Client client,
		ClientThread clientThread, ItemStateService itemState, String categoryMatchText)
	{
		this.panel = panel;
		this.settings = settings;
		this.client = client;
		this.clientThread = clientThread;
		this.itemState = itemState;
		this.categoryMatchText = categoryMatchText;

		setLayout(new DynamicGridLayout(0, 1, 0, 3));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		TeleportRestriction.parseBlocked(blockedCsv(), blocked, thresholds, optionBlocks);
		itemsDisabled = teleportItemsOff(settings);

		// checklistFamilies adds the code-defined fairy-staff family to the
		// generated map — the injected ring requirement is restrictable like
		// an item family's ids but no TSV row owns it.
		for (TeleportRestriction.Family family : families)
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

		// External edits to either key rebuild the checklist state in place.
		panel.registerConfigListener("blockedTeleportItems", this::syncFromConfig);
		panel.registerConfigListener("useTeleportationItems", this::syncFromConfig);
		panel.registerConfigListener("teleportationItemsEnabled", this::syncFromConfig);

		addHierarchyListener(event ->
		{
			if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0)
			{
				updateOwnedRefresh();
			}
		});
		applyFilter("");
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
		boolean showing = true;

		if (itemsDisabled)
		{
			// The hint still honours the search filter: a non-matching query
			// drops the section like every other, while a category-name hit
			// keeps it.
			showing = query.isEmpty() || categoryMatchText.contains(query);
			if (showing)
			{
				add(disabledHint);
			}
		}
		else
		{
			boolean anyShown = false;
			for (RestrictionRow row : rows)
			{
				if (query.isEmpty())
				{
					row.clearSearchExpanded();
				}
				boolean matches = query.isEmpty() || row.searchText.contains(query);
				boolean ownedOk = !ownedOnly || row.isOwned();
				if (matches && ownedOk)
				{
					add(row);
					anyShown = true;
					// A hit on a member label rather than the family name
					// opens the row detail so the matched item is visible.
					if (!query.isEmpty() && !row.nameLower.contains(query))
					{
						row.setSearchExpanded();
					}
				}
			}

			if (anyShown)
			{
				add(footer);
			}
			else
			{
				showing = false;
				if (query.isEmpty() && ownedOnly)
				{
					add(ownedEmpty);
					showing = true;
				}
			}
		}

		revalidate();
		repaint();
		return showing;
	}

	/**
	 * The destination group {@code canonicalDest}'s option covers for the
	 * family headed by {@code rep}, or {@code null} when it resolves to no
	 * option group.
	 */
	private static Set<Integer> optionGroup(int rep, int canonicalDest)
	{
		Map<Integer, Set<Integer>> repIndex =
			TeleportRestriction.optionExpansionIndex().get(rep);
		return repIndex == null ? null : repIndex.get(canonicalDest);
	}

	/**
	 * Whether {@code canonicalDest}'s option is blocked for the family
	 * headed by {@code rep}: the recorded set blocks the option when it
	 * intersects the option's whole destination group — not only when it
	 * names the canonical key. The engine expands any member destination
	 * to the full option ({@link TeleportRestriction#expandOptionDests}),
	 * so a record naming a non-canonical member — a hand edit, or a TSV
	 * reorder that changed which destination is first-seen — blocks the
	 * option, and the checkbox must render the same way. Falls back to the
	 * literal canonical key when the destination resolves to no group.
	 */
	private boolean isOptionBlocked(int rep, int canonicalDest)
	{
		Set<Integer> recorded = optionBlocks.getOrDefault(rep, Set.of());
		Set<Integer> group = optionGroup(rep, canonicalDest);
		return group == null
			? recorded.contains(canonicalDest)
			: !Collections.disjoint(group, recorded);
	}

	/**
	 * Removes every recorded destination of {@code canonicalDest}'s option
	 * group — canonical and non-canonical member records alike — so
	 * re-checking the option box genuinely unblocks an option whose stored
	 * record named a non-canonical member tile.
	 */
	private void clearOptionBlock(int rep, int canonicalDest)
	{
		Set<Integer> recorded = optionBlocks.get(rep);
		if (recorded == null)
		{
			return;
		}
		Set<Integer> group = optionGroup(rep, canonicalDest);
		if (group == null)
		{
			recorded.remove(canonicalDest);
		}
		else
		{
			recorded.removeAll(group);
		}
		if (recorded.isEmpty())
		{
			// No rep key with an empty set — empty
			// records must never serialize.
			optionBlocks.remove(rep);
		}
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
		int count = blocked.size() + thresholds.size();
		for (Set<Integer> dests : optionBlocks.values())
		{
			count += dests.size();
		}
		return count;
	}

	/**
	 * The display names of the families a query would surface: every family
	 * whose {@code searchText} (name + member labels) contains the query and
	 * that passes the current owned-only filter. An empty query lists every
	 * visible family; teleportation-items-disabled lists nothing because the
	 * hint replaces the rows entirely.
	 */
	List<String> matchingLabels(String query)
	{
		List<String> labels = new ArrayList<>();
		if (itemsDisabled)
		{
			return labels;
		}
		for (RestrictionRow row : rows)
		{
			boolean matches = query.isEmpty() || row.searchText.contains(query);
			boolean ownedOk = !ownedOnly || row.isOwned();
			if (matches && ownedOk)
			{
				labels.add(ShortestPathPanel.titleCase(row.family.name()));
			}
		}
		return labels;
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
		clientThread.invokeLater(() ->
		{
			ownedReadQueued.set(false);
			if (!ownedRefreshEnabled)
			{
				return;
			}
			Map<Integer, Integer> owned = OwnedItems.collect(
				client.getItemContainer(InventoryID.INV),
				client.getItemContainer(InventoryID.WORN),
				client.getItemContainer(InventoryID.BANK));
			// The last-seen snapshot may only add ids the live containers
			// lack — a stale extra id keeps its family listed, which is
			// exactly the wanted behavior.
			owned.putAll(itemState.lastSeenBank());
			Set<Integer> nextOwnedFamilies = new HashSet<>();
			for (TeleportRestriction.Family family : families)
			{
				if (!Collections.disjoint(family.memberItemIds(), owned.keySet()))
				{
					nextOwnedFamilies.add(family.displayItemId());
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
	 * them into every row. Runs under the {@link #syncing} guard, so the
	 * setValue / setSelected calls this triggers never write back to config.
	 */
	private void syncFromConfig()
	{
		blocked.clear();
		thresholds.clear();
		optionBlocks.clear();
		TeleportRestriction.parseBlocked(blockedCsv(), blocked, thresholds, optionBlocks);
		itemsDisabled = teleportItemsOff(settings);
		syncing = true;
		try
		{
			for (RestrictionRow row : rows)
			{
				row.syncFromModel();
			}
		}
		finally
		{
			syncing = false;
		}
		applyFilter(lastQuery);
		updateOwnedRefresh();
	}

	/** Whether teleport items are off: the panel's switch is off, or the mode in the plugin settings is None. */
	static boolean teleportItemsOff(Settings settings)
	{
		return !Boolean.TRUE.equals(settings.configured("teleportationItemsEnabled"))
			|| TeleportationItem.NONE.equals(settings.configured("useTeleportationItems"));
	}

	private String blockedCsv()
	{
		Object csv = settings.configured("blockedTeleportItems");
		return csv instanceof String ? (String) csv : "";
	}

	private void writeCsv()
	{
		// A family the master row has fully blocked (rep id in blocked)
		// never emits rep@dest records — stale records would resurface the
		// option blocks on unblock. Empty sets never serialize either.
		Map<Integer, Set<Integer>> serializableBlocks = new HashMap<>();
		for (Map.Entry<Integer, Set<Integer>> entry : optionBlocks.entrySet())
		{
			if (!blocked.contains(entry.getKey()) && !entry.getValue().isEmpty())
			{
				serializableBlocks.put(entry.getKey(), entry.getValue());
			}
		}
		settings.write("blockedTeleportItems",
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
			blocked.clear();
			thresholds.clear();
			optionBlocks.clear();
			writeCsv();
		}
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
		private final JLabel nameLabel;
		private final JCheckBox allow;
		private JSpinner thresholdSpinner;
		// canonical packedDest -> option checkbox, in the options map's
		// first-seen order — kept so syncFromModel can mirror external edits.
		private final Map<Integer, JCheckBox> optionBoxes = new LinkedHashMap<>();

		RestrictionRow(TeleportRestriction.Family family)
		{
			super(new EmptyBorder(4, DETAIL_INDENT, 4, 0));
			this.family = family;
			this.nameLower = family.name().toLowerCase(Locale.ROOT);
			StringBuilder sb = new StringBuilder(nameLower);
			for (String label : family.memberLabels().values())
			{
				sb.append(' ').append(label.toLowerCase(Locale.ROOT));
			}
			for (String optionLabel : family.options().values())
			{
				sb.append(' ').append(optionLabel.toLowerCase(Locale.ROOT));
			}
			this.searchText = sb.toString();

			setOpaque(false);
			setBorder(new EmptyBorder(4, 0, 4, 0));

			JPanel header = new JPanel(new BorderLayout(ICON_LABEL_GAP, 0));

			iconLabel = new JLabel();
			iconLabel.setPreferredSize(new Dimension(
				ShortestPathPanel.CARD_ICON_SIZE, ShortestPathPanel.CARD_ICON_SIZE));
			iconLabel.setHorizontalAlignment(SwingConstants.CENTER);
			panel.loadItemIcon(family.displayItemId(), iconLabel);
			header.add(iconLabel, BorderLayout.WEST);

			// The wrap makes long family names break onto a second line at
			// row width instead of clipping; Title Case matches the config
			// names (the raw name stays the search identity below).
			// The colour goes on before the text: an HTML label renders its text again on
			// every foreground change, so colouring it afterwards would render it twice.
			nameLabel = new JLabel();
			nameLabel.setForeground(nameColor(!isBlocked()));
			nameLabel.setText(ShortestPathPanel.html(ShortestPathPanel.titleCase(family.name())));
			// Clicking the label expands the row; the uncheck tooltip belongs
			// on the checkbox alone. The label tooltip carries the full family
			// name for names that clip at row width.
			nameLabel.setToolTipText(ShortestPathPanel.html(family.name()));
			header.add(nameLabel, BorderLayout.CENTER);

			JPanel controls = new JPanel();
			controls.setOpaque(false);
			controls.setLayout(new BoxLayout(controls, BoxLayout.X_AXIS));

			expander = newExpander();
			expander.setPreferredSize(new Dimension(EXPANDER_WIDTH, 0));
			controls.add(expander);

			allow = new JCheckBox();
			// Selected state is set before the listener is attached so
			// construction never fires a spurious config write.
			allow.setSelected(!isBlocked());
			allow.setToolTipText(ShortestPathPanel.html("Uncheck to never route via " + family.name()));
			allow.addActionListener(e ->
			{
				boolean allowed = allow.isSelected();
				applyAllowedState(allowed);
				if (!syncing)
				{
					if (allowed)
					{
						family.memberItemIds().forEach(blocked::remove);
					}
					else
					{
						blocked.addAll(family.memberItemIds());
						// Blocking supersedes any per-item threshold override.
						family.memberItemIds().forEach(thresholds::remove);
					}
					writeCsv();
				}
			});
			controls.add(allow);
			header.add(controls, BorderLayout.EAST);

			// Clicking anywhere on the header (icon/name area) also toggles the
			// detail well, mirroring the transport cards.
			add(header);
			installExpandListener(header, iconLabel, nameLabel);

			// The shared expandable chrome: the header paints as an
			// opaque dark bar while the detail well keeps the category
			// background behind a thin orange border, like the cards.
			ShortestPathPanel.styleExpandable(header, detail);

			add(detail);

			syncFromModel();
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
				.setColumns(SPINNER_FIELD_WIDTH);
			thresholdSpinner.setToolTipText(ShortestPathPanel.html(thresholdTooltip));
			thresholdSpinner.addChangeListener(e ->
			{
				if (syncing)
				{
					return;
				}
				int value = ((Number) thresholdSpinner.getValue()).intValue();
				if (value > 0)
				{
					for (int id : family.memberItemIds())
					{
						thresholds.put(id, value);
					}
				}
				else
				{
					family.memberItemIds().forEach(thresholds::remove);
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
			for (Map.Entry<Integer, String> option : family.options().entrySet())
			{
				int dest = option.getKey();
				String label = option.getValue();
				if (label == null || label.isBlank())
				{
					// Labels arrive pre-derived and are never blank in
					// practice — fall back to the unpacked coordinates so a
					// checkbox never renders unlabeled.
					WorldPoint point = WorldPointUtil.unpackWorldPoint(dest);
					label = point.getX() + ", " + point.getY() + ", " + point.getPlane();
				}
				JCheckBox optionBox = new JCheckBox(ShortestPathPanel.html(label));
				optionBox.setFont(FontManager.getRunescapeSmallFont());
				// Selected state is set before the listener attaches, so
				// construction never fires a spurious config write — the
				// same discipline the master allow checkbox uses.
				optionBox.setSelected(!isOptionBlocked(rep, dest));
				optionBox.addActionListener(e ->
				{
					if (syncing)
					{
						return;
					}
					if (optionBox.isSelected())
					{
						clearOptionBlock(rep, dest);
					}
					else
					{
						optionBlocks.computeIfAbsent(rep, k -> new HashSet<>()).add(dest);
					}
					writeCsv();
				});
				optionBoxes.put(dest, optionBox);
				detail.add(optionBox);
			}
		}

		/**
		 * The row counts as blocked when any member id is in the blocked set —
		 * a partially blocked CSV renders unchecked, and re-checking clears all
		 * member ids back to allowed.
		 */
		boolean isBlocked()
		{
			for (int id : family.memberItemIds())
			{
				if (blocked.contains(id))
				{
					return true;
				}
			}
			return false;
		}

		boolean isOwned()
		{
			return ownedFamilies.contains(family.displayItemId());
		}

		private int currentThreshold()
		{
			int current = 0;
			for (int id : family.memberItemIds())
			{
				current = Math.max(current, thresholds.getOrDefault(id, 0));
			}
			return current;
		}

		/**
		 * Mirrors the blocked/threshold/option-block model into the
		 * controls. Safe under the syncing guard: suppressed listeners skip
		 * the config write.
		 */
		void syncFromModel()
		{
			boolean blockedNow = isBlocked();
			allow.setSelected(!blockedNow);
			if (thresholdSpinner != null)
			{
				thresholdSpinner.setValue(currentThreshold());
			}
			for (Map.Entry<Integer, JCheckBox> entry : optionBoxes.entrySet())
			{
				entry.getValue().setSelected(
					!isOptionBlocked(family.displayItemId(), entry.getKey()));
			}
			applyAllowedState(!blockedNow);
		}

		private Color nameColor(boolean allowed)
		{
			return allowed ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR;
		}

		private void applyAllowedState(boolean allowed)
		{
			nameLabel.setForeground(nameColor(allowed));
			iconLabel.setEnabled(allowed);
			expander.setEnabled(allowed);
			ShortestPathPanel.applyRowDisabledState(detail, allowed);
		}

		/** The header name — {@link SearchExpandable} reads it to tell
		 * name-label matches from detail-label matches. */
		@Override
		public JLabel getNameLabel()
		{
			return nameLabel;
		}
	}
}
