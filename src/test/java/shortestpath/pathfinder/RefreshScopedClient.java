package shortestpath.pathfinder;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;

/**
 * A {@link Client} that answers repeated player-state reads from a cache while a config refresh
 * runs, and passes every call straight through to the test's client otherwise.
 *
 * <p>One refresh evaluates every transport's requirements and reads the same couple of dozen
 * varbits, varps, skill levels and database rows thousands of times. On a Mockito mock each read
 * costs an invocation record, so those repeats, not the refresh itself, dominated the pathfinder
 * tests. A test cannot change its stubs while a refresh runs, so within one refresh every repeat
 * of a read returns what the first returned; outside a refresh nothing is cached, and a test that
 * re-stubs between refreshes sees its new values on the next one.
 *
 * <p>Only the side-effect-free getters below are cached, and only on the refreshing thread.
 * Script calls and the stack reads that return their results always reach the client, as does
 * anything a search thread asks while a refresh is under way.
 */
final class RefreshScopedClient implements InvocationHandler
{
	private static final Set<String> CACHED_READS = Set.of(
		"getVarbitValue", "getVarpValue", "getBoostedSkillLevel", "getRealSkillLevel", "getTotalLevel",
		"getDBTableRows", "getDBTableField", "getGameState", "getWorldType", "getItemContainer",
		"getClientThread", "getComponentTable");

	private final Client target;
	private final Client proxy;
	private final Map<List<Object>, Object> cache = new HashMap<>();
	private Thread refreshing;

	private RefreshScopedClient(Client target)
	{
		this.target = target;
		this.proxy = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
			this);
	}

	static RefreshScopedClient wrap(Client target)
	{
		return new RefreshScopedClient(target);
	}

	/** The client to hand to the config under test. */
	Client client()
	{
		return proxy;
	}

	/** Runs {@code refresh} with repeated reads cached, then drops the cache. */
	void during(Runnable refresh)
	{
		refreshing = Thread.currentThread();
		try
		{
			refresh.run();
		}
		finally
		{
			refreshing = null;
			cache.clear();
		}
	}

	@Override
	public Object invoke(Object self, Method method, Object[] args) throws Throwable
	{
		if (method.getDeclaringClass() == Object.class)
		{
			return objectMethod(self, method, args);
		}
		if (refreshing != Thread.currentThread() || !CACHED_READS.contains(method.getName()))
		{
			return call(method, args);
		}
		List<Object> key = new ArrayList<>(1 + (args == null ? 0 : args.length));
		key.add(method);
		if (args != null)
		{
			key.addAll(Arrays.asList(args));
		}
		if (cache.containsKey(key))
		{
			return cache.get(key);
		}
		Object value = call(method, args);
		cache.put(key, value);
		return value;
	}

	private Object call(Method method, Object[] args) throws Throwable
	{
		try
		{
			return method.invoke(target, args);
		}
		catch (InvocationTargetException error)
		{
			throw error.getCause();
		}
	}

	private Object objectMethod(Object self, Method method, Object[] args)
	{
		switch (method.getName())
		{
			case "equals":
				return self == args[0];
			case "hashCode":
				return System.identityHashCode(self);
			default:
				return "RefreshScopedClient(" + target + ")";
		}
	}
}
