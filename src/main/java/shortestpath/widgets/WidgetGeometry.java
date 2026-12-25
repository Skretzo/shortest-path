package shortestpath.widgets;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;

import javax.inject.*;

import lombok.*;
import lombok.extern.slf4j.Slf4j;

import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.Tile;
import net.runelite.api.gameval.*;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.client.game.SpriteManager;

import shortestpath.Util;
import shortestpath.WorldPointUtil;

/**
 * Owns the plugin's widget and viewport geometry: the world-map point
 * conversions that turn canvas coordinates into packed world points, the
 * world-map open guard and drawable clip area the map overlays draw
 * through, the minimap clip area the overlays and the menu code draw
 * through, and the last-opened menu position the selection read resolves
 * against. The clip
 * area and the two mask sprites it is built from are cached and invalidated
 * together whenever the minimap widget's bounds change — the self-assigning
 * bounds check is the single invalidation point.
 * <p>
 * This package is a leaf: nothing here may reference the plugin type.
 */
@Slf4j
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class WidgetGeometry
{
	// Underground world maps draw some areas away from their real tiles, and some planes side
	// by side. Per map name, as its map list shows it, the rows of world-map-areas.tsv (made from
	// the game cache by the tooling's WorldMapAreaDumper): {x, y, width, height, dx, dy, plane},
	// where the drawn spot (x, y) shows the real tile (x + dx, y + dy) on that plane, the lowest
	// one drawn there. Comments cost no Plugin Hub tokens, so the layout lives here, not in a class.
	private static final Map<String, List<int[]>> MAP_AREAS = new HashMap<>();

	static
	{
		try
		{
			Util.each("/world-map-areas.tsv", (line, c) -> MAP_AREAS.computeIfAbsent(c[0], k -> new ArrayList<>())
				.add(Arrays.stream(c, 1, 8).mapToInt(Integer::parseInt).toArray()));
		}
		catch (Exception e)
		{
			// The areas only move map clicks and drawing, so a bad file leaves every map as drawn
			// rather than stopping the plugin; WidgetGeometryTest fails on it before it ships
			MAP_AREAS.clear();
			log.warn("Could not read world-map-areas.tsv; underground maps are left unmoved", e);
		}
	}

	private final Client client;
	private final SpriteManager spriteManager;

	/** Where the mouse was when a menu last opened: what {@link #getSelectedWorldPoint()} reads while it is open. */
	@Setter
	private Point menuPoint;
	private Rectangle minimapRectangle = new Rectangle();
	private int minimapMask;
	private Shape minimapClip;
	private int openMapCycle = -1;
	private List<int[]> openMapAreas = List.of();

	public int getSelectedWorldPoint()
	{
		if (client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER) == null)
		{
			Tile tile = client.getTopLevelWorldView().getSelectedSceneTile();
			return tile == null ? WorldPointUtil.UNDEFINED : WorldPointUtil.fromLocalInstance(client, tile.getLocalLocation());
		}
		Point point = client.isMenuOpen() && menuPoint != null ? menuPoint : client.getMouseCanvasPosition();
		int mapPoint = calculateMapPoint(point.getX(), point.getY());
		return mapPoint == WorldPointUtil.UNDEFINED ? mapPoint : realMapPoint(mapPoint);
	}

	// The areas of the open world map, named by one of the map list's texts; read once per
	// client cycle, as the overlays ask per tile
	private List<int[]> openMapAreas()
	{
		if (openMapCycle != client.getGameCycle())
		{
			openMapCycle = client.getGameCycle();
			openMapAreas = List.of();
			Widget mapList = client.getWidget(InterfaceID.Worldmap.MAPLIST_DISPLAY);
			for (Widget text : mapList == null ? new Widget[0] : mapList.getDynamicChildren())
			{
				openMapAreas = MAP_AREAS.getOrDefault(text == null ? null : text.getText(), openMapAreas);
			}
		}
		return openMapAreas;
	}

	// Whether area a draws the spot (x, y)
	private static boolean draws(int[] a, int x, int y)
	{
		return x >= a[0] && y >= a[1] && x < a[0] + a[2] && y < a[1] + a[3];
	}

	// The real tile drawn at a spot of the open world map
	private int realMapPoint(int point)
	{
		int x = WorldPointUtil.unpackWorldX(point);
		int y = WorldPointUtil.unpackWorldY(point);
		for (int[] a : openMapAreas())
		{
			if (draws(a, x, y))
			{
				return WorldPointUtil.packWorldPoint(x + a[4], y + a[5], a[6]);
			}
		}
		return point;
	}

	/**
	 * Where the open world map draws a real tile: in the area holding it on the highest
	 * drawn plane up to the tile's own, so each plane drawn side by side gets its own drawing.
	 */
	public int drawnMapPoint(int point)
	{
		int x = WorldPointUtil.unpackWorldX(point);
		int y = WorldPointUtil.unpackWorldY(point);
		int plane = WorldPointUtil.unpackWorldPlane(point);
		int[] area = null;
		for (int[] a : openMapAreas())
		{
			if (a[6] <= plane && (area == null || a[6] > area[6]) && draws(a, x - a[4], y - a[5]))
			{
				area = a;
			}
		}
		return area == null ? point : WorldPointUtil.packWorldPoint(x - area[4], y - area[5], plane);
	}

	public int calculateMapPoint(int pointX, int pointY)
	{
		WorldMap worldMap = client.getWorldMap();
		Point position = worldMap.getWorldMapPosition();
		int mapPoint = WorldPointUtil.packWorldPoint(position.getX(), position.getY(), 0);
		Point middle = mapWorldPointToGraphicsPoint(mapPoint);
		if (middle == null)
		{
			return WorldPointUtil.UNDEFINED;
		}
		float zoom = worldMap.getWorldMapZoom();
		return WorldPointUtil.dxdy(mapPoint, (int) ((pointX - middle.getX()) / zoom), (int) (-(pointY - middle.getY()) / zoom));
	}

	/** Where the open world map draws the centre of a tile, or {@code null} when the map is closed. */
	public Point mapWorldPointToGraphicsPoint(int packedWorldPoint)
	{
		Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		if (map == null)
		{
			return null;
		}
		WorldMap worldMap = client.getWorldMap();
		Point position = worldMap.getWorldMapPosition();
		float pixelsPerTile = worldMap.getWorldMapZoom();
		int halfTile = (int) (pixelsPerTile - Math.ceil(pixelsPerTile / 2));
		Rectangle bounds = map.getBounds();
		int tilesRight = WorldPointUtil.unpackWorldX(packedWorldPoint) - position.getX()
			+ (int) Math.ceil(bounds.getWidth() / pixelsPerTile) / 2;
		int tilesUp = WorldPointUtil.unpackWorldY(packedWorldPoint) - position.getY() + 1
			+ (int) Math.ceil(bounds.getHeight() / pixelsPerTile) / 2;
		return new Point(bounds.x + (int) (tilesRight * pixelsPerTile) + halfTile,
			bounds.y + bounds.height - (int) (tilesUp * pixelsPerTile) + halfTile);
	}

	/**
	 * The drawable area of the world map: {@code baseRectangle} minus the
	 * overview panel and surface selector while they are open. The overlay
	 * still owns the {@code setClip} call — it deliberately never restores
	 * the clip.
	 */
	public Area getWorldMapClipArea(Rectangle baseRectangle)
	{
		Area clipArea = new Area(baseRectangle);
		for (int id : new int[]{InterfaceID.Worldmap.OVERVIEW_CONTAINER, InterfaceID.Worldmap.MAPLIST_BOX_GRAPHIC0})
		{
			Widget cover = client.getWidget(id);
			if (cover != null && !cover.isHidden())
			{
				clipArea.subtract(new Area(cover.getBounds()));
			}
		}
		return clipArea;
	}

	/** The shape of the minimap, or {@code null} while it is hidden. An ellipse until its mask sprite has loaded. */
	public Shape getMinimapClipArea()
	{
		boolean resized = client.isResized();
		Widget minimap = client.getWidget(!resized ? InterfaceID.Toplevel.MINIMAP
			: client.getVarbitValue(VarbitID.RESIZABLE_STONE_ARRANGEMENT) == 1 ? InterfaceID.ToplevelPreEoc.MINIMAP
			: InterfaceID.ToplevelOsrsStretch.MINIMAP);
		if (minimap == null || minimap.isHidden())
		{
			return null;
		}
		Rectangle bounds = minimap.getBounds();
		int mask = resized ? SpriteID.RESIZE_MAP_MASK : SpriteID.FIXED_MAP_MASK;
		if (minimapClip == null || mask != minimapMask || !bounds.equals(minimapRectangle))
		{
			minimapRectangle = bounds;
			minimapMask = mask;
			BufferedImage sprite = spriteManager.getSprite(mask, 0);
			minimapClip = sprite == null ? null : bufferedImageToPolygon(sprite);
		}
		return minimapClip != null ? minimapClip : new Ellipse2D.Double(bounds.x, bounds.y, bounds.width, bounds.height);
	}

	private Polygon bufferedImageToPolygon(BufferedImage image)
	{
		int outside = image.getRGB(0, 0);
		int width = image.getWidth();
		List<java.awt.Point> points = new ArrayList<>();
		for (int y = 0; y < image.getHeight(); y++)
		{
			int previous = outside;
			for (int x = 0; x < width; x++)
			{
				int colour = image.getRGB(x, y);
				if (colour != outside && previous == outside)
				{
					points.add(new java.awt.Point(x, y));
				}
				if ((colour == outside || x == width - 1) && previous != outside)
				{
					points.add(0, new java.awt.Point(x, y));
				}
				previous = colour;
			}
		}
		Polygon polygon = new Polygon();
		for (java.awt.Point point : points)
		{
			polygon.addPoint(point.x + minimapRectangle.x, point.y + minimapRectangle.y);
		}
		return polygon;
	}
}
