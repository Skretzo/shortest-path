package shortestpath.presentation;

import java.util.*;
import java.util.stream.Collectors;

import javax.inject.*;

import lombok.RequiredArgsConstructor;

import net.runelite.api.*;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;

import shortestpath.*;
import shortestpath.items.ItemStateService;
import shortestpath.pathfinder.*;
import shortestpath.poh.PohService;
import shortestpath.presentation.BankPickupRequirements.BankPickupResult;
import shortestpath.requirement.TransportEligibility;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.Capability;
import shortestpath.transport.*;

/**
 * The presentation leaf: owns the shared edge-annotation and display
 * surface that the protocol serializers, the overlays, and the fairy-ring
 * panel all read — per-edge transport reconstruction, transport label
 * rewriting, POH exit display, the fairy-ring scroll block, and the
 * coarse display facades over the attached {@link PathfinderConfig}.
 * <p>
 * This package is a leaf: nothing here may reference the plugin type.
 * The engine config is late-bound by {@link #attach(PathfinderConfig)}
 * because the shell still constructs it in {@code startUp} and Guice
 * cannot inject it. A detached annotator — one built without its
 * collaborators or never attached — answers every display read with its
 * empty/no-op arm rather than throwing.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class PathAnnotator
{
	/**
	 * Ordered {@code objInfo.contains} matcher → label-prefix pairs for the
	 * teleportation-box arm of {@link #getPohExitInfo}; the first match wins,
	 * and an unmatched (or absent) object info falls back to
	 * {@link #OBJINFO_FALLBACK_LABEL}. Package-visible so the label table is
	 * test-pinned.
	 */
	static final List<List<String>> OBJINFO_LABELS = List.of(
		List.of("Amulet of Glory", "Mounted Glory: "),
		List.of("Mythical cape", "Mythical Cape: "),
		List.of("Xeric's Talisman", "Xeric's Talisman: "),
		List.of("Digsite", "Digsite Pendant: "));
	static final String OBJINFO_FALLBACK_LABEL = "Jewelry Box: ";

	/**
	 * Label prefix per exit-transport type for {@link #getPohExitInfo}; a
	 * type absent from the map (including a null type) passes its display
	 * info through unprefixed, and the teleportation box takes the
	 * {@link #OBJINFO_LABELS} arm instead. The fairy-ring entry's missing
	 * colon is upstream display text, not a typo.
	 */
	static final Map<TransportType, String> EXIT_PREFIX = Map.of(
		TransportType.TELEPORTATION_PORTAL_POH, "Nexus: ",
		TransportType.FAIRY_RING, "Fairy Ring ",
		TransportType.SPIRIT_TREE, "Spirit Tree: ",
		TransportType.WILDERNESS_OBELISK, "Obelisk: ");

	private static final String FAIRY_RING_PREFIX = "(Shortest Path) ";
	private static final String FAIRY_RING_DIAL = "Dial: ";

	private final Client client;
	private final PohService pohService;
	private final ItemStateService itemState;

	/**
	 * Late-bound by {@link #attach(PathfinderConfig)}: the shell still owns
	 * {@link PathfinderConfig} construction, so it cannot ride the
	 * constructor.
	 */
	private PathfinderConfig pathfinderConfig;

	private boolean fairyRingScrolled;
	private boolean fairyRingAdded;
	// The missing-items label of missingItemsSearch, built on the client thread when first drawn.
	private ActiveSearch missingItemsSearch;
	private String missingItemsText;
	// The lines for unlockSource, the suggestions unlockSearch last published, built on the client
	// thread when first drawn.
	private ActiveSearch unlockSearch;
	private List<UnlockSuggestions.Suggestion> unlockSource;
	private List<String> unlockLines = List.of();

	PathAnnotator(PohService pohService, ItemStateService itemState)
	{
		this(null, pohService, itemState);
	}

	/**
	 * Hands over the engine config the shell constructed in {@code startUp}.
	 * Every config-backed read resolves through this attachment; reads made
	 * before it lands take the detached arm.
	 */
	public void attach(PathfinderConfig pathfinderConfig)
	{
		this.pathfinderConfig = pathfinderConfig;
	}

	/**
	 * The label naming the items the displayed route's target needs but the player was not found to
	 * hold, or {@code null} when nothing is missing. Built once per search, on the client thread.
	 */
	public String getMissingTargetItemsText(ActiveSearch search)
	{
		if (search != missingItemsSearch)
		{
			missingItemsSearch = search;
			missingItemsText = null;
		}
		PathfinderResult result = search == null ? null : search.getResult();
		if (missingItemsText == null && result != null)
		{
			Arrival arrival = result.getArrival();
			List<ItemRequirement> missing = arrival == null ? List.of() : arrival.getMissingItems();
			missingItemsText = missing.isEmpty() ? "" : missingItemsLabel(missing);
		}
		return missingItemsText == null || missingItemsText.isEmpty() ? null : missingItemsText;
	}

	/**
	 * One line per set of unlocks that would let an unreachable route reach its target, such as
	 * "Carry 20 Coins to use: Ship Aldarin", "Bring 20 Coins from your bank to use: Ship Aldarin"
	 * when they're in the bank, or "Complete Twilight's Promise and carry 20 Coins to use: Ship
	 * Aldarin, Quetzal Tal Teklan"; empty when there are none. The suggestions arrive after
	 * the search is done, so the lines are rebuilt, on the client thread, whenever the search
	 * publishes a new list.
	 */
	public List<String> getUnlockSuggestionLines(ActiveSearch search)
	{
		List<UnlockSuggestions.Suggestion> suggestions = search == null ? List.of() : search.getUnlockSuggestions();
		if (search != unlockSearch || suggestions != unlockSource)
		{
			unlockSearch = search;
			unlockSource = suggestions;
			List<String> lines = new ArrayList<>();
			for (UnlockSuggestions.Suggestion suggestion : suggestions)
			{
				// Items already in the bank read as a reminder to bring them.
				boolean inBank = suggestion.getEffort() == Capability.Effort.OWNED_ITEMS;
				lines.add(suggestion.getCapability().describe(this::itemName, inBank) + " to use: "
					+ suggestion.getTransports().stream().map(PathAnnotator::transportLabel).distinct()
						.collect(Collectors.joining(", ")));
			}
			unlockLines = lines;
		}
		return unlockLines;
	}

	/** "Ship Aldarin", "Quetzal Aldarin", "Open Gate" */
	private static String transportLabel(Transport transport)
	{
		String type = transport.getType().name().replace('_', ' ').toLowerCase();
		type = Character.toUpperCase(type.charAt(0)) + type.substring(1);
		return transport.getDisplayInfo() != null ? type + " " + transport.getDisplayInfo()
			: transport.getObjectInfo() != null ? transport.getObjectInfo().replaceAll(" \\d+$", "") : type;
	}

	private String itemName(int id)
	{
		// Requirement ids come from other plugins' messages; an invalid or renamed
		// id may resolve to no name rather than crash every rendered frame.
		ItemComposition def = client.getItemDefinition(id);
		String name = def == null ? null : def.getName();
		return name == null || name.isEmpty() || "null".equals(name) ? "Item " + id : name;
	}

	/** "Not found in inventory or bank: Spade, Rope or Knife", one entry per missing item group. */
	private String missingItemsLabel(List<ItemRequirement> missing)
	{
		List<String> groups = new ArrayList<>(missing.size());
		for (ItemRequirement group : missing)
		{
			List<String> names = new ArrayList<>();
			for (ItemRequirement.Branch branch : group.getBranches())
			{
				for (int id : branch.getItemIds())
				{
					names.add(itemName(id));
				}
			}
			groups.add(String.join(" or ", names));
		}
		return "Not found in inventory or bank: " + String.join(", ", groups)
			+ (pathfinderConfig.getHeldItems().isBankSeen() ? "" : " (bank not checked)");
	}

	/**
	 * This reconstructs the candidate transports for a rendered path edge from the current path state.
	 * <p>
	 * The important detail is that path display logic is edge-based, not node-based:
	 * - origin position comes from currentStep
	 * - destination position comes from nextStep
	 * - the applicable transport set may depend on whether the edge transitions into banked state
	 * <p>
	 * That last point is the awkward one. Banking is not represented as its own explicit path edge;
	 * instead the "becomes banked" state change is conflated into the movement/transport edge that
	 * reaches the banked destination step. As a result, callers cannot safely resolve transports from
	 * a single PathStep alone: using only currentStep can miss bank-gated transports, while using only
	 * nextStep loses the origin tile of the edge. This helper therefore takes both steps and resolves
	 * transports for the edge between them.
	 * <p>
	 * When the destination step carries the transport the search actually chose (steps built by
	 * {@link NodeGraph#getPathSteps} do), that transport is the answer and this function returns
	 * it directly as a singleton — reconstruction is only a fallback for identity-less steps
	 * (e.g. steps built via the two-argument {@link PathStep} constructor). The destination-based
	 * fallback remains inherently ambiguous when multiple valid transports share the same
	 * origin/destination pair under the same edge state.
	 * <p>
	 * Note that the fallback also performs filtering by the transport target, so callers of this
	 * function can directly iterate over the returned transports.
	 */
	public Set<Transport> transportsForEdge(PathStep currentStep, PathStep nextStep)
	{
		if (currentStep == null || nextStep == null)
		{
			return Set.of();
		}
		// The step knows which transport produced the edge into it: no reconstruction needed.
		if (nextStep.getTransport() != null)
		{
			return Set.of(nextStep.getTransport());
		}
		if (pathfinderConfig == null)
		{
			// Detached (un-attached or built without collaborators) annotator — no engine config
			// to reconstruct the edge against.
			return Set.of();
		}
		BankVisitState bankVisitState =
			currentStep.getBankVisitState() == BankVisitState.BANKED
				|| nextStep.getBankVisitState() == BankVisitState.BANKED
				? BankVisitState.BANKED : BankVisitState.CARRIED;
		// Get the transports which start from the position of starting step.
		Set<Transport> stepTransports = new HashSet<>(Arrays.asList(
			pathfinderConfig.getTransportsPacked(bankVisitState)
				.getOrDefault(currentStep.getPackedPosition(), TransportAvailability.EMPTY_TRANSPORTS)));
		// Add the teleports, which might be used from anywhere.
		stepTransports.addAll(Arrays.asList(pathfinderConfig.getUsableTeleports(bankVisitState)));
		// Remove transports which do not target the correct location.
		stepTransports.removeIf(transport -> transport.getDestination() != nextStep.getPackedPosition());
		// Remove teleports that share destinations with a local transport type on this edge.
		// For example, if the path uses a QUETZAL (local) transport, suppress QUETZAL_WHISTLE hints.
		// Also suppress them when the edge distance is within the shared type's radius threshold,
		// which occurs when the path is simply walking to a landing site (not teleporting to it).
		Set<TransportType> localTypes = EnumSet.noneOf(TransportType.class);
		for (Transport t : stepTransports)
		{
			if (t.getOrigin() != Transport.UNDEFINED_ORIGIN && t.getType() != null)
			{
				localTypes.add(t.getType());
			}
		}
		int edgeDistance = WorldPointUtil.distanceBetween2D(currentStep.getPackedPosition(), nextStep.getPackedPosition());
		stepTransports.removeIf(t ->
		{
			if (t.getOrigin() != Transport.UNDEFINED_ORIGIN || t.getType() == null)
			{
				return false; // keep local transports
			}
			if (edgeDistance <= 1)
			{
				// A single-tile edge is a walked step, so the path did not teleport
				// here: the destination tile is just a teleport landing site the
				// path passes through or ends at, and the teleport hint is noise.
				return true;
			}
			TransportType sharedType = t.getType().sharesDestinationsWith();
			if (sharedType == null)
			{
				return false; // not a shared-destination teleport, keep it
			}
			// Suppress if a local transport of the shared type is present on this edge (Issue 1),
			// or if the edge is within the shared type's radius threshold, meaning the path is
			// walking to the landing site rather than teleporting there (Issue 2).
			return localTypes.contains(sharedType)
				|| (sharedType.getRadiusThreshold() != null && edgeDistance <= sharedType.getRadiusThreshold());
		});
		return stepTransports;
	}

	public PathStep nextPathStep(List<PathStep> path, int index)
	{
		if (path == null || index < 0 || index + 1 >= path.size())
		{
			return null;
		}
		return path.get(index + 1);
	}

	public String formatTransportDisplay(Transport transport)
	{
		String info = transport.getDisplayInfo();
		if (info == null || info.isEmpty())
		{
			return info;
		}
		if (TransportType.TELEPORTATION_PORTAL_POH.equals(transport.getType()))
		{
			return pohService == null ? info : pohService.apply(info);
		}
		return info;
	}

	/**
	 * Checks if the destination is inside POH and looks ahead in the path to find the exit transport.
	 * If the immediate exit leads to a fairy ring or other notable transport shortly after,
	 * that information is included instead.
	 *
	 * @param destination  The destination point to check
	 * @param path         The full path
	 * @param currentIndex The current index in the path. The overlay passes
	 *                     {@code pathIndex - 1} so the scan starts at the
	 *                     current edge; {@code -1} therefore means "scan
	 *                     from the first path edge", which is where a
	 *                     first-edge exit (e.g. a global teleport out of
	 *                     the house) is found.
	 * @return The display info of the POH exit transport, or null if not applicable
	 */
	public String getPohExitInfo(int destination, List<PathStep> path, int currentIndex)
	{
		if (path == null || currentIndex < -1)
		{
			return null;
		}

		int destX = WorldPointUtil.unpackWorldX(destination);
		int destY = WorldPointUtil.unpackWorldY(destination);

		// Check if destination is inside POH
		if (!PohService.isInsidePoh(destX, destY))
		{
			return null;
		}

		String immediateExitInfo = null;

		// Look ahead in the path to find the next transport that exits POH
		for (int i = currentIndex + 1; i < path.size() - 1; i++)
		{
			int stepLocation = path.get(i).getPackedPosition();
			int nextLocation = path.get(i + 1).getPackedPosition();

			int stepX = WorldPointUtil.unpackWorldX(stepLocation);
			int stepY = WorldPointUtil.unpackWorldY(stepLocation);
			int nextX = WorldPointUtil.unpackWorldX(nextLocation);
			int nextY = WorldPointUtil.unpackWorldY(nextLocation);

			// Check if this step is inside POH but next step is outside (exit transport)
			boolean stepInsidePoh = PohService.isInsidePoh(stepX, stepY);
			boolean nextInsidePoh = PohService.isInsidePoh(nextX, nextY);

			if (stepInsidePoh && !nextInsidePoh)
			{
				// Found the exit transport - get its display info using bank-aware lookup
				PathStep currentStep = path.get(i);
				PathStep nextStep = path.get(i + 1);
				for (Transport transport : transportsForEdge(currentStep, nextStep))
				{
					String exitInfo = formatTransportDisplay(transport);
					if (exitInfo != null && !exitInfo.isEmpty())
					{
						TransportType exitType = transport.getType();
						if (TransportType.TELEPORTATION_BOX.equals(exitType))
						{
							String objInfo = transport.getObjectInfo();
							String label = OBJINFO_FALLBACK_LABEL;
							if (objInfo != null)
							{
								for (List<String> pair : OBJINFO_LABELS)
								{
									if (objInfo.contains(pair.get(0)))
									{
										label = pair.get(1);
										break;
									}
								}
							}
							immediateExitInfo = label + exitInfo;
						}
						else
						{
							String prefix = exitType == null ? null : EXIT_PREFIX.get(exitType);
							immediateExitInfo = prefix == null ? exitInfo : prefix + exitInfo;
						}
					}
					break;
				}
				break;
			}

			// If we've left POH without finding a transport, stop looking
			if (!stepInsidePoh)
			{
				break;
			}
		}

		return immediateExitInfo;
	}

	public CollisionMap getMap()
	{
		return pathfinderConfig == null ? null : pathfinderConfig.getMap();
	}

	/**
	 * WARNING: This is a legacy wrapper for coarse display-oriented callers only.
	 * <p>
	 * It collapses banked/unbanked transport availability into a single view via
	 * PathfinderConfig.getTransports(), which is not valid for path-state-sensitive logic.
	 * <p>
	 * Do not use this for reasoning about which transports are available at a specific
	 * step of a path. Use PathfinderConfig.getTransportAvailability(BankVisitState) and the
	 * path's PathStep state instead.
	 */
	public PrimitiveIntHashMap<Transport[]> getTransports()
	{
		return pathfinderConfig == null ? null : pathfinderConfig.getTransports();
	}

	/**
	 * Every loaded transport grouped by origin for display, including transports the
	 * player cannot currently use. Same layout as {@link #getTransports()}.
	 */
	public PrimitiveIntHashMap<Transport[]> getAllDisplayTransports()
	{
		return pathfinderConfig == null ? null : pathfinderConfig.getAllDisplayTransports();
	}

	public TransportEligibility getEligibility()
	{
		return pathfinderConfig == null ? null : pathfinderConfig.getEligibility();
	}

	/**
	 * The bank-pickup projection for the active path — owned and cached by
	 * the engine config; this facade bridges the attached config in.
	 */
	public BankPickupResult getBankPickup(List<PathStep> path, int pathIndex, ActiveSearch search)
	{
		return pathfinderConfig == null
			? null
			: BankPickupResult.format(client, pathfinderConfig.getBankPickup(path, pathIndex, search));
	}

	/** The bank destination tiles at which routing can record a bank visit. */
	public Set<Integer> getBankApproachTiles()
	{
		Set<Integer> banks = getDestinations("bank");
		return banks == null ? Set.of() : banks;
	}

	public boolean bankAccessible(int point)
	{
		return pathfinderConfig != null && pathfinderConfig.bankAccessible(point);
	}

	public Set<Integer> getDestinations(String destinationType)
	{
		return pathfinderConfig == null ? null : pathfinderConfig.getDestinations(destinationType);
	}

	public boolean hasDestination(String destinationType)
	{
		return pathfinderConfig != null && pathfinderConfig.hasDestination(destinationType);
	}

	public boolean isBankOpen()
	{
		return itemState != null && itemState.getBank() != null;
	}

	public void widgetLoaded(int groupId)
	{
		if (groupId == InterfaceID.FAIRYRINGS_LOG)
		{
			fairyRingScrolled = false;
			fairyRingAdded = false;
		}
	}

	public void postClientTick(ActiveSearch pathfinder)
	{
		if (client == null || pathfinder == null)
		{
			return;
		}

		Widget contents = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
		if (contents == null || contents.isHidden())
		{
			return;
		}

		List<PathStep> path = pathfinder.getPath();
		if (path == null)
		{
			return;
		}

		String code = null;
		for (int i = 1; i < path.size(); i++)
		{
			for (Transport transport : transportsForEdge(path.get(i - 1), path.get(i)))
			{
				if (transport.getType() == TransportType.FAIRY_RING)
				{
					code = transport.getDisplayInfo();
				}
			}
		}
		if (code == null)
		{
			return;
		}
		// The log has no row for the ring's Zanaris option, but B K S goes to the same place.
		code = code.replace("ZANARIS", "B K S");

		Widget favorites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
		Widget row = favorites == null ? null : findFairyRingRow(favorites.getStaticChildren(), code);
		int offset = 0;
		if (row != null)
		{
			offset = favorites.getRelativeY();
			// RuneLite uses the favorite's text as the code for tag search and menu actions, so label it separately.
			if (favorites.getDynamicChildren().length == 0)
			{
				int x = row.getOriginalX();
				int width = row.getFont().getTextWidth(FAIRY_RING_PREFIX);
				row.setOriginalX(x + width);
				row.revalidate();
				Widget prefix = favorites.createChild(WidgetType.TEXT);
				prefix.setText(FAIRY_RING_PREFIX);
				prefix.setTextColor(0x00FF00);
				prefix.setTextShadowed(true);
				prefix.setFontId(row.getFontId());
				prefix.setOriginalX(x);
				prefix.setOriginalY(row.getOriginalY());
				prefix.setOriginalWidth(width);
				prefix.setOriginalHeight(row.getOriginalHeight());
				prefix.revalidate();
			}
		}
		else
		{
			row = findFairyRingRow(contents.getDynamicChildren(), code);
			// The hideout has its own line in the log, which shows the next code in white and dials it when clicked.
			if (code.equals("A I R - D L R - D J Q - A J S"))
			{
				row = client.getWidget(InterfaceID.FairyringsLog.HIDEOUT);
			}
			if (row == null || row.isHidden())
			{
				// The log hides rings the server hasn't named because they were never visited, so name the route's
				// ring for the game to list it on its next rebuild.
				for (int dbRow : client.getDBTableRows(DBTableID.Fairyring.ID))
				{
					if (code.equals(client.getDBTableField(dbRow, DBTableID.Fairyring.COL_CODE, 0)[0]))
					{
						Widget ringWidget = client.getWidget((Integer) client.getDBTableField(dbRow, DBTableID.Fairyring.COL_TEXT_COMPONENT, 0)[0]);
						// Only an unvisited ring has no name, so an empty name means this is the ring to add.
						if (ringWidget != null && ringWidget.getText().isEmpty())
						{
							fairyRingAdded = true;
							// Clear the options before the game lists it, so it can't send a click the server doesn't expect.
							ringWidget.clearActions();
							ringWidget.setText("<br>Not in travel log");
							Widget fave = client.getWidget((Integer) client.getDBTableField(dbRow, DBTableID.Fairyring.COL_FAVE_ICON_COMPONENT, 0)[0]);
							if (fave != null)
							{
								fave.clearActions();
								// The game never restores the heart's sprite, so this hides it until the log reopens.
								fave.setSpriteId(-1);
							}
						}
						break;
					}
				}
				return;
			}
			String label = row.getText();
			if (!label.startsWith(FAIRY_RING_PREFIX))
			{
				row.setText(FAIRY_RING_PREFIX + (fairyRingAdded ? FAIRY_RING_DIAL : "") + label);
				// The label wraps the hideout's codes onto another line, so make the list a line longer to fit it.
				if (row.getId() == InterfaceID.FairyringsLog.HIDEOUT)
				{
					contents.setScrollHeight(contents.getScrollHeight() + 12);
				}
			}
		}
		row.setTextColor(0x00FF00);

		// The game can rebuild the rows after opening, but the jump should only happen once.
		if (!fairyRingScrolled && contents.getScrollHeight() > contents.getHeight())
		{
			fairyRingScrolled = true;
			client.runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.FairyringsLog.SCROLLBAR,
				InterfaceID.FairyringsLog.CONTENTS, offset + row.getRelativeY());
		}
	}

	private static Widget findFairyRingRow(Widget[] rows, String code)
	{
		for (Widget row : rows)
		{
			if (row == null || row.isHidden())
			{
				continue;
			}

			String label = row.getText();
			if (label == null)
			{
				continue;
			}
			// Strip only our own prefixes, so a row another plugin labelled (like Hunter Rumours) doesn't match.
			String rowCode = label.replace(FAIRY_RING_PREFIX, "").replace(FAIRY_RING_DIAL, "");
			if (code.equals(rowCode))
			{
				return row;
			}
		}
		return null;
	}
	public Set<Integer> getFilteredTargets()
	{
		return pathfinderConfig.getFilteredTargets();
	}
	public Transport[] getAllTeleports()
	{
		return pathfinderConfig.getAllTeleports();
	}
	public Transport[] getUsableTeleports(boolean banked)
	{
		return pathfinderConfig.getUsableTeleports(banked ? shortestpath.pathfinder.BankVisitState.BANKED : shortestpath.pathfinder.BankVisitState.CARRIED);
	}
	public String explainUnavailable(Transport transport)
	{
		return pathfinderConfig.explainUnavailable(transport);
	}

}
