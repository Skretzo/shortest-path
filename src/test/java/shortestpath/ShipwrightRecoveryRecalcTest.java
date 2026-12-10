package shortestpath;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.when;

import java.util.List;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;
import shortestpath.pathfinder.ActiveSearch;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.sailing.SailingMooring;
import shortestpath.pathfinder.sailing.SailingMoorings;
import shortestpath.transport.Transport;

/**
 * A recovery routes to the shipwright, not the gangplank. Once paid, the boat's port varbit moves it to that mooring,
 * the plugin recalculates, and the new route walks to the gangplank and boards the boat moored there.
 */
public class ShipwrightRecoveryRecalcTest
{
	private static final int CATHERBY = 6;

	@Test
	public void aRecoveryStartsAtTheShipwrightAndThePaidRouteIsRecalculated()
	{
		try (PluginApiHarness api = new PluginApiHarness())
		{
			api.settings.set("boatRecoveryThreshold", 100000);
			api.settings.set("currencyThreshold", 100000);
			api.carry(ItemID.COINS, 100000);
			Client client = api.client();
			skiffAt(client, CATHERBY);

			// From Musa Point's shipwright to a dive spot at sea that only the player's own boat reaches
			ActiveSearch before = api.path(new WorldPoint(2947, 3147, 0), new WorldPoint(2979, 3085, 0));
			assertTrue(before.getResult().isReached());
			Transport recovery = firstSailing(before.getPath());
			assertTrue(recovery.getDisplayInfo(), recovery.getDisplayInfo().startsWith("Recover skiff"));
			SailingMooring mooring = SailingMoorings.all().stream()
				.filter(m -> m.shipwright() == recovery.getOrigin()).findFirst()
				.orElseThrow(() -> new AssertionError("the recovery is taken at a shipwright"));

			// The shipwright brings the boat: its port varbit now holds that mooring's dock
			when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(mooring.dock());
			VarbitChanged changed = new VarbitChanged();
			changed.setVarbitId(VarbitID.SAILING_BOAT_1_PORT);
			api.plugin.onVarbitChanged(changed);

			ActiveSearch after = api.shown();
			assertNotSame("the route is recalculated", before, after);
			api.awaitDone(after);
			assertTrue(after.getResult().isReached());
			Transport sail = firstSailing(after.getPath());
			assertTrue(sail.getDisplayInfo(), sail.getDisplayInfo().startsWith("Sail skiff"));
			assertEquals("the boat is boarded at the gangplank", mooring.landTile(), sail.getOrigin());
			assertEquals("from where the player stands", recovery.getOrigin(), after.getPath().get(0).getPackedPosition());
			assertTrue("the paid recovery's estimate covered the walk to the gangplank",
				after.getResult().getPathCost() <= before.getResult().getPathCost());
		}
	}

	private static Transport firstSailing(List<PathStep> path)
	{
		return path.stream().map(PathStep::getTransport)
			.filter(t -> t != null && t.getType() == shortestpath.transport.TransportType.SAILING)
			.findFirst().orElseThrow(() -> new AssertionError("no sailing in " + path.stream()
				.map(step -> WorldPointUtil.unpackWorldPoint(step.getPackedPosition()) + (step.getTransport() == null ? ""
					: " " + step.getTransport().getType() + " " + step.getTransport().getDisplayInfo()))
				.collect(java.util.stream.Collectors.toList())));
	}

	// A skiff in slot 1 moored at dock, with a recovery fee of 4,125 coins
	private static void skiffAt(Client client, int dock)
	{
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TYPE)).thenReturn(1);
		when(client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT)).thenReturn(dock);
		when(client.getDBTableField(DBTableID.SailingBoat.Row.SAILING_BOAT_SKIFF,
			DBTableID.SailingBoat.COL_RETRIEVAL_COST, 0)).thenReturn(new Object[]{3750});
		when(client.getDBTableField(DBTableID.SailingBoat.Row.SAILING_BOAT_SKIFF,
			DBTableID.SailingBoat.COL_HULL_OPTION, 0)).thenReturn(new Object[]{100});
		when(client.getDBTableField(100, DBTableID.SailingBoatHull.COL_FACILITY_STATS, 0)).thenReturn(new Object[]{101});
		when(client.getDBTableField(101, DBTableID.SailingBoatFacilityStats.COL_BOAT_ADDITIONAL_RECOVERY_COST_PERCENTAGE, 0))
			.thenReturn(new Object[]{10});
	}
}
