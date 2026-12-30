package shortestpath.presentation;

import java.util.*;
import java.util.stream.Collectors;

import javax.inject.*;

import lombok.*;

import net.runelite.api.*;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;

import shortestpath.*;
import shortestpath.items.ItemStateService;
import shortestpath.pathfinder.*;
import shortestpath.poh.PohService;
import shortestpath.requirement.model.*;
import shortestpath.transport.*;

/**
 * The presentation leaf: owns the shared edge-annotation and display
 * surface that the protocol serializers, the overlays, and the fairy-ring
 * panel all read — per-edge transport reconstruction, transport label
 * rewriting, POH exit display, the fairy-ring scroll block, and the
 * coarse display facades over the attached {@link PathfinderConfig}.
 * <p>
 * This package is a leaf: nothing here may reference the plugin type.
 * The engine config is set late because the shell still constructs it in
 * {@code startUp} and Guice cannot inject it.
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

	/** The engine config, set in {@code startUp}, where the shell constructs it. */
	@Getter
	@Setter
	private PathfinderConfig pathfinderConfig;

	private boolean fairyRingScrolled;
	private boolean fairyRingAdded;
	// The missing-items label of missingItemsResult, built on the client thread when first drawn.
	private PathfinderResult missingItemsResult;
	private String missingItemsText;

	/**
	 * The label naming the items the displayed route's target needs but the player was not found to
	 * hold, or {@code null} when nothing is missing. Built once per route, on the client thread.
	 */
	public String getMissingTargetItemsText(ActiveSearch search)
	{
		PathfinderResult result = search == null ? null : search.getResult();
		if (result != missingItemsResult)
		{
			missingItemsResult = result;
			missingItemsText = null;
		}
		if (missingItemsText == null && result != null)
		{
			Arrival arrival = result.getArrival();
			List<ItemRequirement> missing = arrival == null ? List.of() : arrival.getMissingItems();
			missingItemsText = missing.isEmpty() ? "" : missingItemsLabel(missing);
		}
		return missingItemsText == null || missingItemsText.isEmpty() ? null : missingItemsText;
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
					names.add(itemName(id, "Item " + id));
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
	 * When the destination step carries the transport the search actually chose (steps the search
	 * builds do), that transport is the answer and this function returns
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
		// The step knows which transport produced the edge into it: no reconstruction needed.
		if (nextStep.getTransport() != null)
		{
			return Set.of(nextStep.getTransport());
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
			// A single-tile edge is a walked step, so the path did not teleport
			// here: the destination tile is just a teleport landing site the
			// path passes through or ends at, and the teleport hint is noise.
			// Suppress if a local transport of the shared type is present on this edge (Issue 1),
			// or if the edge is within the shared type's radius threshold, meaning the path is
			// walking to the landing site rather than teleporting there (Issue 2).
			TransportType sharedType = t.getType().sharesDestinationsWith();
			return edgeDistance <= 1 || sharedType != null && (localTypes.contains(sharedType)
				|| sharedType.getRadiusThreshold() != null && edgeDistance <= sharedType.getRadiusThreshold());
		});
		return stepTransports;
	}

	/**
	 * The next step for display hints. A sailing leg's steps are filled in before the landing step that carries its
	 * transport, so the hint is shown where the leg is boarded, by looking past them, and not again where it docks.
	 */
	public PathStep nextPathStep(List<PathStep> path, int index)
	{
		PathStep current = path.get(index);
		PathStep next = path.get(index + 1);
		if (current.isSailing())
		{
			return isSailingLeg(next) ? null : next;
		}
		int landing = index + 1;
		while (landing < path.size() && path.get(landing).isSailing()) landing++;
		return landing < path.size() && isSailingLeg(path.get(landing))
			&& path.get(landing).getTransport().getOrigin() == current.getPackedPosition() ? path.get(landing) : next;
	}

	private static boolean isSailingLeg(PathStep step)
	{
		return step.getTransport() != null && step.getTransport().getType() == TransportType.SAILING;
	}

	public String formatTransportDisplay(Transport transport)
	{
		String info = transport.getDisplayInfo();
		return info != null && !info.isEmpty() && transport.getType() == TransportType.TELEPORTATION_PORTAL_POH
			? pohService.apply(info) : info;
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
		if (!PohService.isInsidePoh(destination))
		{
			return null;
		}

		// Look ahead in the path to find the next transport that exits POH
		for (int i = currentIndex + 1; i < path.size() - 1 && PohService.isInsidePoh(path.get(i).getPackedPosition()); i++)
		{
			if (PohService.isInsidePoh(path.get(i + 1).getPackedPosition()))
			{
				continue;
			}
			// Found the exit transport - get its display info using bank-aware lookup
			for (Transport transport : transportsForEdge(path.get(i), path.get(i + 1)))
			{
				String exitInfo = formatTransportDisplay(transport);
				if (exitInfo == null || exitInfo.isEmpty())
				{
					return null;
				}
				TransportType exitType = transport.getType();
				if (exitType != TransportType.TELEPORTATION_BOX)
				{
					return exitType == null ? exitInfo : EXIT_PREFIX.getOrDefault(exitType, "") + exitInfo;
				}
				String objInfo = transport.getObjectInfo();
				for (List<String> pair : OBJINFO_LABELS)
				{
					if (objInfo != null && objInfo.contains(pair.get(0)))
					{
						return pair.get(1) + exitInfo;
					}
				}
				return OBJINFO_FALLBACK_LABEL + exitInfo;
			}
			return null;
		}
		return null;
	}

	/** The route's bank stop at step {@code index}, listing what to take out there once the bank has been seen. */
	public RoutePlan.BankStop getBankStop(List<PathStep> path, int index, ActiveSearch search)
	{
		BankPickupAnalysis pickup = pathfinderConfig.getBankPickup(path, index, search);
		return new RoutePlan.BankStop(index, path.get(index).getPackedPosition(),
			pickup == null ? List.of() : pickupPhrases(pickup), pickup == null ? Set.of() : pickup.bankItemIds);
	}

	/**
	 * One phrase per group of alternative pickups, joined by " or ", with identical phrases
	 * collapsed (two edges can ask for the same items).
	 */
	List<String> pickupPhrases(BankPickupAnalysis pickup)
	{
		return pickup.pickupAlternatives.stream()
			.map(alternatives -> alternatives.stream().map(this::formatPickups).collect(Collectors.joining(" or ")))
			.distinct().collect(Collectors.toList());
	}

	/** A pickup map (item id to quantity) as a comma-separated, human-readable string. */
	String formatPickups(Map<Integer, Long> pickups)
	{
		return pickups.entrySet().stream().map(entry ->
		{
			long quantity = entry.getValue();
			String name = itemName(entry.getKey(), "Unknown item");
			if (!TransportItems.CURRENCIES.contains(entry.getKey()))
			{
				return quantity + " " + name;
			}
			return quantity > 1 ? name + " (" + String.format("%,d", quantity) + ")" : name;
		}).collect(Collectors.joining(", "));
	}

	private String itemName(int id, String fallback)
	{
		// Requirement ids can come from other plugins' messages; an invalid or renamed id may
		// resolve to no name.
		ItemComposition definition = client.getItemDefinition(id);
		String name = definition == null ? null : definition.getName();
		return name == null || name.isEmpty() || "null".equals(name) ? fallback : name;
	}

	/** Bumped whenever the player's items change, so cached route plans are rebuilt. */
	public int itemStateRevision()
	{
		return itemState.itemStateRevision();
	}

	public boolean isBankOpen()
	{
		return itemState.getBank() != null;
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
		if (pathfinder == null)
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
}
