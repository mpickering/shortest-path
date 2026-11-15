package shortestpath;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;
import shortestpath.debug.ShortestPathDebugPlugin;
import shortestpath.transportlogger.TransportLoggerPlugin;

@SuppressWarnings("unchecked")
public class ShortestPathPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(ShortestPathPlugin.class, PluginMessageTestPlugin.class,
			ShortestPathDebugPlugin.class, TransportLoggerPlugin.class);
		RuneLite.main(args);
	}
}
