package shortestpath.transport.parser;

import org.junit.Assert;
import org.junit.Test;
import shortestpath.requirement.model.ItemRequirement;
import shortestpath.requirement.model.TransportItems;
import shortestpath.requirement.model.Unlock;

/**
 * Pins the {@code UNLOCK_<NAME>=1} grammar contract: an unlock token is only
 * legal in its {@code =1} form, and any other quantity — or any quantity on an
 * unknown unlock name — is a loud {@link IllegalArgumentException} wherever the
 * token appears (pure cell, OR branch, or AND term).
 */
public class ItemRequirementParserTest
{
	/**
	 * Asserts the parse fails with exactly {@link IllegalArgumentException}.
	 * A {@link NumberFormatException} is a subclass and would be softened into
	 * dropping the whole Items cell, so it must not satisfy these tests.
	 */
	private static void assertRejected(String cell)
	{
		try
		{
			new ItemRequirementParser().parse(cell);
		}
		catch (IllegalArgumentException e)
		{
			Assert.assertSame("Wrong exception type for " + cell,
				IllegalArgumentException.class, e.getClass());
			return;
		}
		Assert.fail("Expected IllegalArgumentException for " + cell);
	}

	@Test
	public void bankCoinsAreTakenFromTheBank()
	{
		ItemRequirement.Branch branch = new ItemRequirementParser().parse("BANK_COINS=4125")
			.getRequirements().get(0).getBranches().get(0);
		Assert.assertTrue(branch.isFromBank());
		Assert.assertArrayEquals(new int[]{995}, branch.getItemIds());
		Assert.assertEquals(4125, branch.getQuantity());
		Assert.assertFalse(new ItemRequirementParser().parse("COINS=1")
			.getRequirements().get(0).getBranches().get(0).isFromBank());
		Assert.assertNull("only coins have a bank form", new ItemRequirementParser().parse("BANK_LAW_RUNE=1"));
	}

	@Test
	public void zeroQuantityUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=0");
	}

	@Test
	public void greaterThanOneQuantityUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=2");
	}

	@Test
	public void negativeQuantityUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=-1");
	}

	@Test
	public void unknownUnlockNameIsRejected()
	{
		assertRejected("UNLOCK_BOGUS=1");
	}

	@Test
	public void nonNumericUnlockQuantityIsRejected()
	{
		assertRejected("13393=1&UNLOCK_XERICS_HONOUR=abc");
	}

	@Test
	public void missingQuantityUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR");
	}

	@Test
	public void emptyQuantityUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=");
	}

	@Test
	public void extraEqualsUnlockIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=1=1");
	}

	@Test
	public void overflowingUnlockQuantityIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=99999999999");
	}

	@Test
	public void leadingZeroUnlockQuantityIsRejected()
	{
		// '=1' is a grammar contract: only the literal string "1" is legal,
		// so numerically equal spellings such as '01' are malformed.
		assertRejected("UNLOCK_XERICS_HONOUR=01");
	}

	@Test
	public void signedUnlockQuantityIsRejected()
	{
		assertRejected("UNLOCK_XERICS_HONOUR=+1");
	}

	@Test
	public void lowercaseUnlockWithBadQuantityIsRejected()
	{
		// The cell is uppercased before parsing, so case never hides a bad token.
		assertRejected("unlock_xerics_honour=2");
	}

	@Test
	public void nonOneUnlockInsideOrGroupIsRejected()
	{
		assertRejected("AXE=1|UNLOCK_XERICS_HONOUR=2");
	}

	@Test
	public void nonOneUnlockInsideAndGroupIsRejected()
	{
		assertRejected("13393=1&UNLOCK_XERICS_HONOUR=0");
	}

	@Test
	public void legalUnlockTokenParsesToUnlockOnlyBranch()
	{
		TransportItems items = new ItemRequirementParser().parse("UNLOCK_XERICS_HONOUR=1");

		Assert.assertNotNull("UNLOCK_*=1 must parse", items);
		Assert.assertEquals("One ANDed requirement", 1, items.getRequirements().size());

		ItemRequirement requirement = items.getRequirements().get(0);
		Assert.assertEquals("One OR branch", 1, requirement.getBranches().size());

		ItemRequirement.Branch branch = requirement.getBranches().get(0);
		Assert.assertTrue("Branch must be unlock-only", branch.isUnlockOnly());
		Assert.assertEquals("Branch carries the named unlock", Unlock.XERICS_HONOUR, branch.getUnlock());
	}

	@Test
	public void lowercaseUnlockTokenParses()
	{
		TransportItems items = new ItemRequirementParser().parse("unlock_xerics_honour=1");

		Assert.assertNotNull("Lowercase UNLOCK_*=1 must parse", items);
		ItemRequirement.Branch branch = items.getRequirements().get(0).getBranches().get(0);
		Assert.assertEquals(Unlock.XERICS_HONOUR, branch.getUnlock());
	}

	@Test
	public void unlockInsideOrGroupIsAReliefAlternative()
	{
		TransportItems items = new ItemRequirementParser().parse("1351=1|UNLOCK_CANOE_AXE=1");

		Assert.assertNotNull("OR group with an unlock must parse", items);
		Assert.assertEquals("One ANDed requirement", 1, items.getRequirements().size());

		ItemRequirement requirement = items.getRequirements().get(0);
		Assert.assertEquals("Item branch plus unlock branch", 2, requirement.getBranches().size());
		Assert.assertFalse("First branch is the carried item", requirement.getBranches().get(0).isUnlockOnly());

		ItemRequirement.Branch unlockBranch = requirement.getBranches().get(1);
		Assert.assertTrue("Second branch is unlock-only", unlockBranch.isUnlockOnly());
		Assert.assertEquals(Unlock.CANOE_AXE, unlockBranch.getUnlock());
	}

	@Test
	public void unlockInsideAndGroupIsAGate()
	{
		TransportItems items = new ItemRequirementParser().parse("13393=1&UNLOCK_XERICS_HONOUR=1");

		Assert.assertNotNull("AND group with an unlock must parse", items);
		Assert.assertEquals("Item requirement and unlock gate", 2, items.getRequirements().size());
		Assert.assertFalse(items.getRequirements().get(0).getBranches().get(0).isUnlockOnly());

		ItemRequirement.Branch gate = items.getRequirements().get(1).getBranches().get(0);
		Assert.assertTrue("Second requirement is an unlock-only gate", gate.isUnlockOnly());
		Assert.assertEquals(Unlock.XERICS_HONOUR, gate.getUnlock());
	}
}
