# Shortest Path

Draws the shortest path to a chosen destination on the map (right click a spot on the world map or shift right click a tile to use).

![illustration](https://user-images.githubusercontent.com/53493631/154380329-e1cacdce-a589-4ac3-b6d8-d0dc19f88b2a.png)

## Issues, bugs, suggestions and help

|Problem|Link|
|:--|:-:|
|**🐛 Bug report**<br>Report an issue encountered while using the plugin, or take a look at [already reported bugs](../../issues?q=is%3Aopen+is%3Aissue+label%3Abug).|[![issue](https://github.com/user-attachments/assets/983e048d-75c6-4fb8-9dd4-accbdc4588c0)](../../issues/new?assignees=&labels=bug&projects=&template=bug_report.md&title=)|
|**💡 Feature request**<br>Request a new feature or suggestion, or take a look at [already reported enhancements](../../issues?q=is%3Aopen+is%3Aissue+label%3Aenhancement).|[![feature](https://github.com/user-attachments/assets/983e048d-75c6-4fb8-9dd4-accbdc4588c0)](../../issues/new?assignees=&labels=enhancement&projects=&template=feature_request.md&title=)|
|**💬 Discord server**<br>Found a bug, need help with using the plugin, or just want to talk about it with other people?|[![discord](https://github.com/user-attachments/assets/db4d6bfd-9529-4d94-b03d-6c3fd69f855a)](https://discord.gg/uX47xg8u3M)|

## Features, examples and options

Read the [plugin wiki](../../wiki) for info about features, examples and plugin options.

## Detecting your house

With the optional [POH API](https://runelite.net/plugin-hub/show/poh-api) plugin installed, routes use the
teleports that are built in your own house, per account. Turn on **Enable POH Teleports** in the sidebar and
visit your house once. While you are in your house, POH API also shows the way to the teleport the route uses,
which can be turned off in its own settings. Without it, routes use the house settings in the sidebar.

## Using Shortest Path from other plugins

Other plugins can show paths, query routes and require items at a destination (a spade for a
dig spot, quest items) through plugin messages: see [cross-plugin communication](docs/Cross-plugin-communication.md).

## Coordinate dump

Generate the transport and destination coordinate JSON with:

```bash
python3 scripts/dump_transport_coordinates.py
```

Pass additional arguments when needed:

```bash
python3 scripts/dump_transport_coordinates.py --pretty --output build/transport-coordinates.json
```

## Developer tooling

Developer dashboards and OSRS cache dumpers live in [shortest-path-tooling](https://github.com/osrs-pathfinding/shortest-path-tooling).
The published dashboard is available on GitHub Pages: `https://skretzo.github.io/shortest-path/`
