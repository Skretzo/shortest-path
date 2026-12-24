package shortestpath;

import java.awt.*;
import java.awt.event.ItemEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.*;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.*;
import net.runelite.api.*;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.game.*;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.*;
import net.runelite.client.ui.components.*;
import net.runelite.client.ui.overlay.*;
import net.runelite.client.util.*;
import lombok.RequiredArgsConstructor;
import shortestpath.items.ItemStateService;
import shortestpath.settings.*;
import shortestpath.poh.*;
import shortestpath.transport.BalloonRoute;

/**
 * Sidebar panel hosting the route-affecting plugin options. The keys stay on
 * {@link ShortestPathConfig} as hidden items; this panel is their only rendered
 * surface and reads/writes them through the {@link Settings} service — keyed
 * configured reads for control state, {@link Settings#write} for edits and
 * {@link Settings#listen} for same-key sync — so live recalculation rides the
 * same {@code ConfigChanged} path as a settings-panel edit.
 *
 * <p>The body is a two-state {@link CardLayout} under a pinned search
 * strip: a landing tile grid — one raised tile per section carrying its
 * icon, name and a live count — and, after a tile click, that section's
 * {@link CategoryPanel} filling the view with a back arrow returning to
 * the grid. A non-empty query filters the drilled section's rows in
 * place.</p>
 */
public class ShortestPathPanel extends PluginPanel
{
	private static final int CARD_ICON_SIZE = 16;
	private static final int ICON_LABEL_GAP = 4;
	/** Indents a detail well under the icon column, so its rows line up with the name. */
	static final Border DETAIL_BORDER = new EmptyBorder(4, CARD_ICON_SIZE + ICON_LABEL_GAP, 4, 0);
	static final int SPINNER_FIELD_WIDTH = 6;
	static final int SUB_LIST_INDENT = 16;
	/** The highest threshold every spinner row accepts. */
	private static final int MAX_THRESHOLD = 10000;
	/** The {@link CardLayout} name of the landing tile grid. */
	private static final String HOME_VIEW = "home";
	private static final int TILE_GAP = 4;
	/**
	 * One tile edge: the content column (viewport width minus the 8px
	 * side insets) minus the grid gap, split across the two columns.
	 */
	private static final int TILE_EDGE = (PluginPanel.PANEL_WIDTH - 2 * 8 - TILE_GAP) / 2;
	private static final int TILE_ICON_SIZE = 32;
	private static final String SEARCH_TOOLTIP = "Search transports, unlocks and restrictions";
	private static final String OWNED_FILTER_KEY = "restrictionsOwnedOnly";
	private static final int FOOTER_BUTTON_EDGE = 22;
	private static final int FOOTER_ICON_SIZE = 18;
	private static final String GITHUB_URL = "https://github.com/Skretzo/shortest-path";
	private static final String DISCORD_URL = "https://discord.gg/uX47xg8u3M";
	private static final ImageIcon GITHUB_ICON = footerIcon("github_icon.png");
	private static final ImageIcon DISCORD_ICON = footerIcon("discord_icon.png");
	private static final String OWNED_FILTER_TOOLTIP =
		"Only show teleports for items in your inventory, equipment or bank";
	static final String OWNED_EMPTY_LINE_1 =
		"No teleport items detected in inventory, equipment or bank.";
	static final String OWNED_EMPTY_LINE_2 =
		"Bank items are remembered from the last time you opened it on this account.";
	static final String RESTRICTIONS_DISABLED_HINT =
		"Teleportation items are disabled. Turn on Teleportation Items or Teleportation Tablets under Transports, "
			+ "with a mode other than None in the plugin configuration, to restrict individual items.";

	static final BufferedImage CHEVRON = ImageUtil.luminanceOffset(
		ImageUtil.loadImageResource(ShortestPathPanel.class, "/shortestpath/expand.png"), -121);
	static final ImageIcon SECTION_EXPAND_ICON = new ImageIcon(CHEVRON);
	static final ImageIcon SECTION_RETRACT_ICON = new ImageIcon(ImageUtil.rotateImage(CHEVRON, Math.PI / 2));

	final Settings settings;
	// Held for the restrictions category (per-item sprites, owned-items
	// detection) so the constructor signature does not churn as cards land.
	final Client client;
	final ClientThread clientThread;
	private final ItemManager itemManager;
	private final SpriteManager spriteManager;
	final ItemStateService itemState;
	// The Settings tile posts an overlay-config menu click on the shared
	// bus; the event's overlay must resolve back to this plugin so the
	// config surface knows which settings page to open.
	final EventBus eventBus;
	final Plugin plugin;
	final IconTextField searchBar;
	final List<CategoryPanel> categories = new ArrayList<>();
	final List<TransportFamilyCard> transportCards = new ArrayList<>();

	/**
	 * Unregistration handles for every {@link Settings#listen} callback this
	 * panel (and its cards/restriction list) registered. {@link Settings} is
	 * a singleton that outlives the panel — {@link #dispose()} runs them all
	 * on teardown so a dead panel neither keeps firing nor stays reachable.
	 */
	private final List<Runnable> unlisteners = new CopyOnWriteArrayList<>();
	/** Set while {@link #bind} copies stored values into controls. */
	boolean mirroring;

	RestrictionListPanel restrictionListPanel;
	/**
	 * The two-state body: the {@link #HOME_VIEW} tile grid or one drilled
	 * {@link CategoryPanel} filling it — swapped by {@link CardLayout}
	 * name, never stacked.
	 */
	private final JPanel body = new JPanel(new CardLayout());
	private final JPanel grid = new JPanel(new DynamicGridLayout(0, 2, TILE_GAP, TILE_GAP));
	private final List<Tile> tiles = new ArrayList<>();

	ShortestPathPanel(Settings settings, Client client,
		ClientThread clientThread, ItemManager itemManager,
		SpriteManager spriteManager, ItemStateService itemState,
		EventBus eventBus, Plugin plugin)
	{
		super(false);

		this.settings = settings;
		this.client = client;
		this.clientThread = clientThread;
		this.itemManager = itemManager;
		this.spriteManager = spriteManager;
		this.itemState = itemState;
		this.eventBus = eventBus;
		this.plugin = plugin;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		searchBar = new IconTextField();
		searchBar.setIcon(IconTextField.Icon.SEARCH);
		searchBar.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		searchBar.setHoverBackgroundColor(ColorScheme.DARK_GRAY_HOVER_COLOR);
		searchBar.setToolTipText(SEARCH_TOOLTIP);
		searchBar.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				onSearchChanged();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				onSearchChanged();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				onSearchChanged();
			}
		});
		searchBar.addClearListener(this::onSearchChanged);

		JPanel topPanel = new JPanel(new BorderLayout());
		topPanel.setBorder(new EmptyBorder(8, 10, 8, 10));
		topPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		topPanel.add(searchBar, BorderLayout.CENTER);
		add(topPanel, BorderLayout.NORTH);

		body.setBackground(ColorScheme.DARK_GRAY_COLOR);
		body.add(homeView(), HOME_VIEW);
		add(body, BorderLayout.CENTER);

		buildTransportsCategory();
		buildRestrictionsCategory();
		buildPohCategory();
		loadItemIcon(ItemID.WHITECOG, addTile("Settings", this::openConfigurationPanel, () -> ""), TILE_ICON_SIZE);
		showHome();
	}

	// ---- Section builders -------------------------------------------------

	private void buildTransportsCategory()
	{
		CategoryPanel transports = new CategoryPanel("Transports", this::showHome);
		try
		{
			Util.each("/panel-cards.tsv", (line, cols) ->
			{
				List<SearchRow> extraRows = new ArrayList<>();
				for (String key : cols[2].isEmpty() ? new String[0] : cols[2].split(","))
				{
					extraRows.add(configRow(key));
				}
				if ("useHotAirBalloons".equals(cols[0]))
				{
					// Which baskets are stocked is account state, not routing
					// state, so the group stays editable while the balloon
					// family itself is switched off.
					SearchRow basketRoutes = enumSetGroupRow("balloonLogBasketRoutes",
						BalloonRoute.class, "Log Basket Routes", List.of(BalloonRoute.values()));
					basketRoutes.component.putClientProperty(ALWAYS_ENABLED, Boolean.TRUE);
					extraRows.add(basketRoutes);
				}
				addFamilyCard(transports, cols[0], Integer.parseInt(cols[1]), false, extraRows);
			});
		}
		catch (IOException e)
		{
			throw new IllegalStateException("failed to load panel-cards.tsv", e);
		}
		List<TransportFamilyCard> cards = List.copyOf(transportCards);
		// The tile wears the world map's transport POI glyph, a client sprite.
		loadSpriteIcon(SpriteID.Mapfunction.TRANSPORTATION, addSection(transports, () ->
			cards.stream().filter(card -> card.getMasterControl().isSelected()).count() + "/" + cards.size() + " on"),
			TILE_ICON_SIZE);
	}

	private void buildRestrictionsCategory()
	{
		CategoryPanel restrictionsCategory = new CategoryPanel("Teleport Restrictions", this::showHome);
		restrictionListPanel = new RestrictionListPanel(this, restrictionsCategory.matchText);
		restrictionsCategory.addRow(new SearchRow(restrictionListPanel, restrictionsCategory.matchText));

		JCheckBox owned = new JCheckBox("Owned");
		owned.setOpaque(false);
		owned.setToolTipText(html(OWNED_FILTER_TOOLTIP));
		// Saved like the other settings, so the filter stays on after a restart. A click writes
		// the key, and the write's listener echo applies it.
		owned.addActionListener(e -> write(OWNED_FILTER_KEY, owned.isSelected()));
		bind(() ->
		{
			owned.setSelected(settings.configured(OWNED_FILTER_KEY));
			owned.setForeground(owned.isSelected() ? ColorScheme.BRAND_ORANGE : Color.WHITE);
			restrictionListPanel.setOwnedOnly(owned.isSelected());
		}, OWNED_FILTER_KEY);
		restrictionsCategory.header.add(owned, BorderLayout.EAST);
		loadItemIcon(ItemID.RING_OF_DUELING_8, addSection(restrictionsCategory, () ->
		{
			int restricted = restrictionListPanel.restrictionCount();
			return restrictionListPanel.itemsDisabled ? "Items disabled"
				: restricted == 0 ? "All allowed" : restricted + " restricted";
		}), TILE_ICON_SIZE);
	}

	/**
	 * The house section is a single flat transport-family card: the
	 * {@code usePoh} master gates the same dim/disable contract every
	 * family card carries, and the detail rows — the sub-feature toggles
	 * plus the two captioned sets of collapsible enum groups — sit always
	 * expanded beneath it without the expandable frame. One card is the
	 * whole section, so the collapsible chrome would only frame a lone
	 * boxed block; the flat variant reads like a plain labelled group.
	 */
	private void buildPohCategory()
	{
		CategoryPanel poh = new CategoryPanel("Player-Owned House", this::showHome);

		List<SearchRow> detail = new ArrayList<>();
		for (String key : List.of("usePohFairyRing", "usePohSpiritTree", "usePohObelisk", "pohJewelleryBoxTier"))
		{
			detail.add(configRow(key));
		}
		// The five nexus groups and the mounted group share identical
		// chrome — the captions split them into their two named sets.
		detail.add(captionRow("Portal Nexus", configName("pohNexusPortals")));
		detail.addAll(setGroupedSubListRows("pohNexusPortals", PohNexusPortal.class, PohNexusPortal::group));
		detail.add(captionRow("Mounted Items", configName("pohMountedItems")));
		detail.add(enumSetGroupRow("pohMountedItems", PohMountedItem.class,
			"All items", List.of(PohMountedItem.values())));

		addFamilyCard(poh, "usePoh", ItemID.POH_TABLET_TELEPORTTOHOUSE, true, detail);
		loadItemIcon(ItemID.POH_TABLET_TELEPORTTOHOUSE,
			addSection(poh, () -> settings.<Boolean>configured("usePoh") ? "On" : "Off"), TILE_ICON_SIZE);
	}

	// ---- Navigation ---------------------------------------------------------

	/**
	 * The landing view: a two-column grid of tiles — one per section
	 * (icon, name and a live count line, drilling into the section on
	 * click) plus a Settings tile that opens the plugin's stock config
	 * page — over a footer row of external link buttons.
	 */
	private JComponent homeView()
	{
		grid.setOpaque(false);

		FixedWidthPanel content = new FixedWidthPanel();
		content.setLayout(new DynamicGridLayout(0, 1, 0, 5));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(new EmptyBorder(PluginPanel.BORDER_OFFSET, 8, PluginPanel.BORDER_OFFSET, 8));
		content.add(grid);
		content.add(linkRow());
		return scrollView(content);
	}

	/** {@code content} pinned to the top of a fixed-width view that only scrolls vertically. */
	static JScrollPane scrollView(JComponent content)
	{
		FixedWidthPanel view = new FixedWidthPanel();
		view.setLayout(new BorderLayout());
		view.add(content, BorderLayout.NORTH);
		JScrollPane scrollPane = new JScrollPane(view);
		scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		return scrollPane;
	}

	/**
	 * Adds a built section, which its tile opens to fill the body under the
	 * pinned search strip. Returns the tile's icon label.
	 */
	private JLabel addSection(CategoryPanel category, Supplier<String> status)
	{
		String name = category.categoryName;
		categories.add(category);
		body.add(category, name);
		return addTile(name, () -> ((CardLayout) body.getLayout()).show(body, name), status);
	}

	private JLabel addTile(String name, Runnable onClick, Supplier<String> status)
	{
		Tile tile = new Tile(name, onClick, status);
		tiles.add(tile);
		grid.add(tile);
		return tile.iconLabel;
	}

	/**
	 * Back to the tile grid — the count lines recompute so the tiles
	 * always show live state.
	 */
	private void showHome()
	{
		((CardLayout) body.getLayout()).show(body, HOME_VIEW);
		refreshTiles();
	}

	private void refreshTiles()
	{
		tiles.forEach(tile -> tile.statusLabel.setText(tile.status.get()));
	}

	/**
	 * Deep-links into the plugin's stock config page — the Settings tile
	 * posts the same overlay-config menu click a real overlay right-click
	 * would send, so the config surface resolves the page to open off the
	 * event overlay's plugin.
	 */
	private void openConfigurationPanel()
	{
		eventBus.post(new OverlayMenuClicked(
			new OverlayMenuEntry(MenuAction.RUNELITE_OVERLAY_CONFIG, null, null),
			// Draws nothing and is never registered: the click only needs its plugin.
			new Overlay(plugin)
			{
				@Override
				public Dimension render(Graphics2D graphics)
				{
					return null;
				}
			}));
	}

	/**
	 * The footer link row under the tile grid: a thin divider, then small
	 * square chromeless buttons opening the project's GitHub page and the
	 * Discord invite through the system browser.
	 */
	private JComponent linkRow()
	{
		JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 0));
		row.setOpaque(false);
		row.setBorder(new CompoundBorder(
			new MatteBorder(1, 0, 0, 0, ColorScheme.MEDIUM_GRAY_COLOR),
			new EmptyBorder(6, 0, 0, 0)));
		row.add(linkButton(GITHUB_ICON, "GitHub", GITHUB_URL));
		row.add(linkButton(DISCORD_ICON, "Discord", DISCORD_URL));
		return row;
	}

	private static JButton linkButton(ImageIcon icon, String tooltip, String url)
	{
		JButton button = new JButton(icon);
		// The URL doubles as the action command so headless checks can
		// read the target without firing a real browser open.
		button.setActionCommand(url);
		button.addActionListener(e -> LinkBrowser.browse(url));
		button.setToolTipText(tooltip);
		button.setPreferredSize(new Dimension(FOOTER_BUTTON_EDGE, FOOTER_BUTTON_EDGE));
		button.setMargin(new Insets(0, 0, 0, 0));
		button.setContentAreaFilled(false);
		button.setBorderPainted(false);
		button.setFocusPainted(false);
		button.setOpaque(false);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		return button;
	}

	private static ImageIcon footerIcon(String file)
	{
		BufferedImage image = ImageUtil.loadImageResource(
			ShortestPathPanel.class, "/shortestpath/" + file);
		return new ImageIcon(
			ImageUtil.resizeImage(image, FOOTER_ICON_SIZE, FOOTER_ICON_SIZE));
	}

	// ---- Card + row builders ------------------------------------------------

	/**
	 * Creates a transport-family card bound to {@code useKey} and appends it to
	 * the category as a searchable row. The card title is the config item name
	 * minus its leading "Use " (the checkbox carries the on/off meaning). Its
	 * detail starts with the family's {@code cost*} threshold, the key named
	 * like {@code useKey} with the other prefix, when there is one.
	 *
	 * <p>{@code flat} drops the collapsible chrome — used where a card is a
	 * section's only row (the house section), so its detail sits always
	 * expanded beneath the master row rather than behind a lone boxed
	 * expander.
	 */
	private void addFamilyCard(CategoryPanel category, String useKey, int iconItemId, boolean flat,
		List<SearchRow> extraRows)
	{
		String name = configName(useKey);
		String title = name.startsWith("Use ") ? name.substring("Use ".length()) : name;
		List<SearchRow> rows = new ArrayList<>();
		String costKey = "cost" + useKey.substring("use".length());
		if (ConfigKey.forKey(costKey) != null)
		{
			rows.add(configRow(costKey));
		}
		rows.addAll(extraRows);
		StringBuilder search = new StringBuilder(name);
		for (SearchRow row : rows)
		{
			search.append(' ').append(row.text);
		}
		TransportFamilyCard card = new TransportFamilyCard(this, useKey, title, description(useKey), iconItemId, flat, rows);
		transportCards.add(card);
		category.addRow(new SearchRow(card, searchable(search.toString())));
	}

	private SearchRow labeledRow(String name, String description, JComponent control)
	{
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		JLabel label = new JLabel(html(name));
		label.setForeground(Color.WHITE);
		label.setToolTipText(html(description));
		row.add(label, BorderLayout.CENTER);
		row.add(control, BorderLayout.EAST);
		return new SearchRow(row, searchable(name));
	}

	/**
	 * A control bound to a config key: the key's name and description label it,
	 * and {@code mirror} copies the stored value into it. The control's own
	 * listener stores edits through {@link #write}.
	 */
	private SearchRow configRow(String keyName, JComponent control, Runnable mirror)
	{
		control.setToolTipText(html(description(keyName)));
		bind(mirror, keyName);
		return labeledRow(configName(keyName), description(keyName), control);
	}

	/** The row for a key: a checkbox, a spinner or a combo box, by the key's type. */
	private SearchRow configRow(String keyName)
	{
		Class<?> type = ConfigKey.forKey(keyName).getType();
		return type == Boolean.class ? checkRow(keyName) : type == Integer.class ? spinnerRow(keyName) : comboRow(keyName);
	}

	private SearchRow checkRow(String keyName)
	{
		JCheckBox checkBox = new JCheckBox();
		checkBox.addActionListener(e -> write(keyName, checkBox.isSelected()));
		return configRow(keyName, checkBox, () -> checkBox.setSelected(settings.configured(keyName)));
	}

	private SearchRow spinnerRow(String keyName)
	{
		JSpinner spinner = new JSpinner(new SpinnerNumberModel(0, 0, MAX_THRESHOLD, 1));
		((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setColumns(SPINNER_FIELD_WIDTH);
		spinner.addChangeListener(e -> write(keyName, spinner.getValue()));
		// A hand-edited stored value can lie outside the bounds, which the spinner's model rejects.
		return configRow(keyName, spinner, () -> spinner.setValue(
			Math.max(0, Math.min(MAX_THRESHOLD, settings.<Integer>configured(keyName)))));
	}

	private SearchRow comboRow(String keyName)
	{
		Enum<?> value = settings.configured(keyName);
		JComboBox<Enum<?>> combo = new JComboBox<>(value.getDeclaringClass().getEnumConstants());
		combo.addItemListener(e ->
		{
			if (e.getStateChange() == ItemEvent.SELECTED)
			{
				write(keyName, combo.getSelectedItem());
			}
		});
		SearchRow row = configRow(keyName, combo, () -> combo.setSelectedItem(settings.configured(keyName)));
		PanelComboStyle.apply(combo);
		return row;
	}

	/**
	 * A section caption inside a card detail well — names the grouped rows
	 * that follow it, rendered in the panel's regular row typography so it
	 * reads as an ordinary label rather than a small secondary hint. The
	 * caption is pure chrome: it owns no control, but it dims with the card
	 * master like every detail row, and its search text covers the
	 * section's config name so a matching query keeps the card surfaced.
	 */
	private SearchRow captionRow(String caption, String configName)
	{
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		JLabel label = new JLabel(caption);
		label.setForeground(Color.WHITE);
		row.add(label, BorderLayout.CENTER);
		return new SearchRow(row, searchable(caption, configName));
	}

	/**
	 * A {@code Set<Enum>} config rendered as one {@link CollapsibleEnumGroup}
	 * per value of {@code groupingFn}, emitted in the group enum's
	 * declaration order (e.g. PortalGroup STANDARD … OTHER). Grouping is
	 * display-only — the member checkboxes keep the same
	 * read-set → checkbox → write-EnumSet mechanics the flat sub-list used.
	 */
	private <E extends Enum<E>, G extends Enum<G>> List<SearchRow> setGroupedSubListRows(
		String keyName, Class<E> type, Function<E, G> groupingFn)
	{
		Map<G, List<E>> buckets = new LinkedHashMap<>();
		for (E constant : type.getEnumConstants())
		{
			buckets.computeIfAbsent(groupingFn.apply(constant), g -> new ArrayList<>())
				.add(constant);
		}
		List<G> groupOrder = new ArrayList<>(buckets.keySet());
		groupOrder.sort(Comparator.comparingInt(Enum::ordinal));
		List<SearchRow> rows = new ArrayList<>();
		for (G group : groupOrder)
		{
			rows.add(enumSetGroupRow(keyName, type,
				titleCase(group.name().toLowerCase(Locale.ROOT)), buckets.get(group)));
		}
		return rows;
	}

	/**
	 * One {@link CollapsibleEnumGroup} over {@code members} as a searchable
	 * row: display text is the group label, search text covers the config
	 * name, the label and every member label so a member-only query still
	 * surfaces (and expands) the group.
	 */
	private <E extends Enum<E>> SearchRow enumSetGroupRow(
		String keyName, Class<E> type, String groupLabel, List<E> members)
	{
		CollapsibleEnumGroup<E> group = new CollapsibleEnumGroup<>(
			this, keyName, type, groupLabel, members, description(keyName));
		StringBuilder search = new StringBuilder(configName(keyName)).append(' ').append(groupLabel);
		for (E member : members)
		{
			search.append(' ').append(member);
		}
		return new SearchRow(group, searchable(search.toString()));
	}

	// ---- Config access ------------------------------------------------------

	/**
	 * Runs {@code mirror}, which copies stored values into controls, now and
	 * whenever one of {@code keys} changes. {@link Settings#write} runs the
	 * key's listeners inside the write, so without the {@link #mirroring}
	 * guard a control's own listener would write the mirrored value back.
	 * The home tiles count the same keys, so they refresh along.
	 */
	void bind(Runnable mirror, String... keys)
	{
		Runnable guarded = () ->
		{
			mirroring = true;
			try
			{
				mirror.run();
			}
			finally
			{
				mirroring = false;
			}
			refreshTiles();
		};
		guarded.run();
		for (String key : keys)
		{
			unlisteners.add(settings.listen(key, guarded));
		}
	}

	/** Stores what the player set in a control; a control that only mirrors the stored value writes nothing back. */
	void write(String key, Object value)
	{
		if (!mirroring)
		{
			settings.write(key, value);
		}
	}

	/**
	 * Drop every config listener this panel registered. Called from plugin
	 * shutdown before the panel reference is released.
	 */
	void dispose()
	{
		unlisteners.forEach(Runnable::run);
		unlisteners.clear();
	}

	private String configName(String keyName)
	{
		return ConfigKey.forKey(keyName).getLabel();
	}

	private String description(String keyName)
	{
		return ConfigKey.forKey(keyName).getDescription();
	}

	@SuppressWarnings("unchecked")
	<E extends Enum<E>> Set<E> currentSet(String keyName, Class<E> type)
	{
		Set<E> set = EnumSet.noneOf(type);
		Set<?> value = settings.configured(keyName);
		if (value != null)
		{
			set.addAll((Set<E>) value);
		}
		return set;
	}

	/**
	 * Inventory/equipment/bank contents changed: refresh the restriction
	 * checklist's owned-item snapshot. The container reads themselves are
	 * marshalled onto the client thread inside {@link RestrictionListPanel}.
	 */
	void onItemContainersChanged()
	{
		if (restrictionListPanel != null)
		{
			restrictionListPanel.refreshOwnedItems();
		}
	}

	/** The icon slot at the left of a card's header, the gap to the name included. */
	JLabel iconLabel(int itemId)
	{
		JLabel label = new JLabel("", SwingConstants.CENTER);
		label.setBorder(new EmptyBorder(0, 0, 0, ICON_LABEL_GAP));
		label.setPreferredSize(new Dimension(CARD_ICON_SIZE + ICON_LABEL_GAP, CARD_ICON_SIZE));
		loadItemIcon(itemId, label, CARD_ICON_SIZE);
		return label;
	}

	/**
	 * Same item-icon load at a caller-chosen edge size — the home tiles
	 * render their category sprite larger than the 16px card icons.
	 */
	void loadItemIcon(int itemId, JLabel label, int size)
	{
		AsyncBufferedImage image = itemManager.getImage(itemId);
		image.onLoaded(() -> SwingUtilities.invokeLater(() ->
			label.setIcon(new ImageIcon(ImageUtil.resizeImage(image, size, size)))));
	}

	/**
	 * The client-sprite counterpart to {@link #loadItemIcon}: some tiles
	 * carry cache sprites rather than item imagery (the Display tile uses
	 * the Settings&gt;Display monitor glyph). {@code getSpriteAsync} runs
	 * through {@link ClientThread}, which re-queues the request until the
	 * sprite cache is loaded — the icon lands whenever the client reaches
	 * the login screen.
	 */
	void loadSpriteIcon(int spriteId, JLabel label, int size)
	{
		spriteManager.getSpriteAsync(spriteId, 0, image ->
			SwingUtilities.invokeLater(() ->
				label.setIcon(new ImageIcon(ImageUtil.resizeImage(image, size, size)))));
	}

	// ---- Search -------------------------------------------------------------

	/**
	 * Live filter across the drilled sections: every section rebuilds its
	 * own visible rows in place on each keystroke; clearing restores the
	 * full row set.
	 */
	private void onSearchChanged()
	{
		categories.forEach(category -> category.applyQuery(searchBar.getText().trim()));
	}

	static String searchable(String... parts)
	{
		return String.join(" ", parts).toLowerCase(Locale.ROOT);
	}

	/**
	 * Wraps {@code text} in an {@code <html>} body: a label or checkbox
	 * renders {@code <html>}-tagged content word-wrapped to its laid-out
	 * width instead of clipping at the fixed 225px viewport. Applied to
	 * every panel label that can outgrow its row.
	 */
	static String html(String text)
	{
		return "<html>" + text + "</html>";
	}

	/**
	 * Capitalises the first letter of every word — the same convention
	 * RuneLite's {@code TitleCaseListCellRenderer} applies to enum values —
	 * so data-derived labels (restriction family names) match the Title
	 * Case the config names carry. Word boundaries: whitespace, '(' and
	 * '-'.
	 */
	static String titleCase(String text)
	{
		StringBuilder sb = new StringBuilder(text.length());
		boolean wordStart = true;
		for (int i = 0; i < text.length(); i++)
		{
			char c = text.charAt(i);
			if (c == ' ' || c == '\t' || c == '(' || c == '-')
			{
				wordStart = true;
			}
			else if (wordStart && Character.isLetter(c))
			{
				c = Character.toUpperCase(c);
				wordStart = false;
			}
			else
			{
				wordStart = false;
			}
			sb.append(c);
		}
		return sb.toString();
	}

	/**
	 * Dims a whole row subtree (labels grey out via their disabled rendering)
	 * and disables every interactive descendant. Kept package-visible as the
	 * seam the teleport-restriction rows reuse for their blocked state.
	 */

	/**
	 * Client-property marker keeping a detail-row subtree editable no
	 * matter the surrounding row/card state — used by controls like the
	 * balloon log-basket routes, which record account state (which baskets
	 * the account has stocked) and must stay editable even while the
	 * transport family itself is switched off.
	 */
	static final String ALWAYS_ENABLED = "shortestpath.alwaysEnabled";

	static void applyRowDisabledState(Component component, boolean enabled)
	{
		if (component instanceof JComponent
			&& Boolean.TRUE.equals(((JComponent) component).getClientProperty(ALWAYS_ENABLED)))
		{
			return;
		}
		component.setEnabled(enabled);
		if (component instanceof Container)
		{
			for (Component child : ((Container) component).getComponents())
			{
				applyRowDisabledState(child, enabled);
			}
		}
	}

	/**
	 * One home-grid tile: a square raised button — centered section icon
	 * on top, the bold section name beneath it and a live count line at
	 * the bottom — painted with a bevelled edge that lowers while the
	 * button is pressed and an orange accent that lifts while armed
	 * (hover). A real {@link JButton}, so Swing's button model supplies
	 * the armed/pressed states and the click action for free; the labels
	 * inside carry no listeners of their own, so a click anywhere on the
	 * tile reaches the button.
	 */
	static final class Tile extends JButton
	{
		private static final SoftBevelBorder RAISED = new SoftBevelBorder(BevelBorder.RAISED);
		private static final SoftBevelBorder LOWERED = new SoftBevelBorder(BevelBorder.LOWERED);
		/**
		 * The tile's own text inset — the platform button border, though
		 * never painted, would otherwise shrink the label column.
		 */
		private static final int TEXT_INSET = 4;

		/** The live count line under the name. */
		private final Supplier<String> status;
		private final JLabel iconLabel = new JLabel("", SwingConstants.CENTER);
		private final JLabel statusLabel = new JLabel("", SwingConstants.CENTER);

		Tile(String name, Runnable onClick, Supplier<String> status)
		{
			this.status = status;
			setLayout(new BorderLayout());
			// The bevel + fill are painted by hand, so the platform
			// button chrome stays off — only the model states are wanted.
			setContentAreaFilled(false);
			setBorderPainted(false);
			setFocusPainted(false);
			setOpaque(false);
			setBorder(new EmptyBorder(TEXT_INSET, TEXT_INSET, TEXT_INSET, TEXT_INSET));
			setToolTipText(name);
			addActionListener(e -> onClick.run());
			// Armed/pressed transitions repaint so the pressed animation
			// shows even though no UI delegate draws a state effect.
			getModel().addChangeListener(e -> repaint());

			iconLabel.setPreferredSize(new Dimension(0, TILE_ICON_SIZE + 8));
			add(iconLabel, BorderLayout.NORTH);

			// The html wrap keeps long names ("Teleport Restrictions",
			// "Player-Owned House") readable at the tile edge; a single
			// token wider than the allotted label width ("Player-Owned")
			// falls back to the small font rather than clipping mid-glyph.
			JLabel nameLabel = new JLabel(
				html("<center>" + name + "</center>"), SwingConstants.CENTER);
			nameLabel.setForeground(Color.WHITE);
			Font bold = FontManager.getRunescapeBoldFont();
			// The html wrap only breaks at spaces, so the longest word decides whether the bold font fits.
			int widest = Arrays.stream(name.split(" ")).mapToInt(nameLabel.getFontMetrics(bold)::stringWidth).max().getAsInt();
			nameLabel.setFont(widest <= TILE_EDGE - 2 * TEXT_INSET ? bold : FontManager.getRunescapeSmallFont());
			add(nameLabel, BorderLayout.CENTER);

			statusLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			statusLabel.setFont(FontManager.getRunescapeSmallFont());
			add(statusLabel, BorderLayout.SOUTH);
		}

		/**
		 * Square preferred size: the uniform grid then resolves every
		 * cell to the same square bounds at the pinned content width.
		 */
		@Override
		public Dimension getPreferredSize()
		{
			return new Dimension(TILE_EDGE, TILE_EDGE);
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			g.setColor(ColorScheme.DARKER_GRAY_COLOR);
			g.fillRect(0, 0, getWidth(), getHeight());
			super.paintComponent(g);

			(getModel().isPressed() ? LOWERED : RAISED)
				.paintBorder(this, g, 0, 0, getWidth(), getHeight());

			g.setColor(ColorScheme.BRAND_ORANGE);
			if (getModel().isArmed())
			{
				g.drawRect(3, 3, getWidth() - 7, getHeight() - 7);
			}
			else
			{
				g.drawLine(3, getHeight() - 4, getWidth() - 4, getHeight() - 4);
			}
		}
	}

	/** A row of a section or a card, with the lowercase text a search matches it on. */
	@RequiredArgsConstructor
	static final class SearchRow
	{
		final JComponent component;
		final String text;
	}
}
