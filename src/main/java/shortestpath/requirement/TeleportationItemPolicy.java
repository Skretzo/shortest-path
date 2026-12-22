package shortestpath.requirement;

import lombok.Value;
import shortestpath.settings.TeleportItemFilter;

/**
 * The teleport item settings as routing reads them, shared by the requirement chain
 * ({@link Requirements#check}) and the eligibility snapshot
 * ({@link TransportEligibility#usable}): which kinds the inventory and the bank may
 * supply, and whether items the player does not have count too. The bank never
 * supplies more than the inventory may.
 */
@Value
public class TeleportationItemPolicy
{
	/** No item teleport is allowed. */
	public static final TeleportationItemPolicy NONE =
		new TeleportationItemPolicy(TeleportItemFilter.NONE, TeleportItemFilter.NONE, false);

	TeleportItemFilter inventory, bank;
	boolean unowned;

	public TeleportationItemPolicy(TeleportItemFilter inventory, TeleportItemFilter bank, boolean unowned)
	{
		this.inventory = inventory;
		this.bank = bank.compareTo(inventory) < 0 ? bank : inventory;
		this.unowned = unowned;
	}

	/** Whether an item teleport of this kind is allowed at all. */
	public boolean allows(boolean consumable)
	{
		return inventory.allows(consumable);
	}

	/** Whether routes may visit a bank for transports, and bank items count after it. */
	public boolean usesBank()
	{
		return bank != TeleportItemFilter.NONE;
	}
}
