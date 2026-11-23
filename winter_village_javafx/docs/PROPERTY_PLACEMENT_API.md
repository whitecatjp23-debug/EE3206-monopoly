# Winter Village 房产放置 API

![4 栋小房子](house-development.png)

![升级为红色旅馆](hotel-upgrade.png)

## 结构

```text
winter_village_javafx/
├── src/main/java/wintervillage/
│   ├── WinterVillageView.java          # 3D 场景、HUD、房产 API 入口
│   ├── board/
│   │   ├── PropertyHotelLayer.java     # 房子 / 旅馆的加载、缩放、摆放和状态
│   │   ├── BoardGeometry.java          # 40 格棋盘坐标
│   │   ├── MonopolyBoardModel.java     # 湖面棋盘模型和瓷砖顶面高度
│   │   ├── TileDef.java                # 格子名称、类型、颜色、价格
│   │   └── TileType.java               # PROPERTY / CHANCE / ...
│   └── asset/ModelAssetLoader.java     # GLB -> JavaFX MeshView
├── assets/hotels/
│   ├── house_green_01.glb              # 1–4 栋小房子
│   ├── hotel_red_01.glb
│   └── hotel_green_01.glb              # 4 栋后升级的旅馆
└── docs/PROPERTY_PLACEMENT_API.md
```

## 基本用法

```java
WinterVillageView view = new WinterVillageView(true);

int tile = 1; // 0..39，且必须是 TileType.PROPERTY

// 建造 1 栋小房子；返回当前房子数量 1..4
int count = view.addHouse(tile);

// 再建 3 栋后，升级为旅馆（需要 4 栋房子）
view.addHouse(tile);
view.addHouse(tile);
view.addHouse(tile);
view.upgradeHotel(tile, PropertyHotelLayer.HotelStyle.RED);

// 查询
int houses = view.houseCountAt(tile);          // 旅馆时为 0
PropertyHotelLayer.HotelStyle hotel = view.hotelAt(tile);
int totalHouses = view.totalHouses();
int developedTiles = view.developedTileCount();

// 拆除该地块全部房子/旅馆
view.clearProperty(tile);
```

## 规则

- `addHouse(tile)`：一次加 1 栋，最多 4 栋。
  - 已有旅馆时抛 `IllegalStateException`。
  - 已有 4 栋时抛 `IllegalStateException`。
- `upgradeHotel(tile, style)`：
  - 必须有 4 栋房子；不足 4 栋抛异常。
  - 成功后移除 4 栋房子，放置红色或绿色旅馆。
  - 已有旅馆时只替换旅馆颜色/样式，返回 `true`。
- `clearProperty(tile)`：移除房子和旅馆，返回是否实际拆除。
- 只能操作 `TileType.PROPERTY` 的街道地产格。
- 同一地产格同一时间只能有一个旅馆；旅馆和房子不会共存。

## 直接使用底层 Layer

`WinterVillageView` 会把操作结果同步到右下角状态栏。若只需要 3D 层：

```java
PropertyHotelLayer layer = view.getPropertyHotels();
layer.addHouse(1);
layer.upgradeHotel(1, PropertyHotelLayer.HotelStyle.GREEN);
layer.clearProperty(1);
```

底层 Layer 的模型缩放规则：

- 小房子：占格子短边的 36%
- 旅馆：占格子短边的 68%
- 4 栋小房子沿地块长边排成一行
- 旅馆放在地块中心
- 所有模型会随棋盘位置自动朝向，保持地面接触

## 资产路径

启动参数会指定：

```bash
-Dwinter.village.hotels.root="$DIR/assets/hotels"
```

未指定时依次查找：

```text
assets/hotels/<asset>.glb
winter_village_javafx/assets/hotels/<asset>.glb
```

`build.sh` 会从父项目的
`blender_assets/exports/buildings/` 同步：
`house_green_01`、`hotel_red_01`、`hotel_green_01`。

## 运行 UI

```bash
cd winter_village_javafx
./run.sh
```

点击右上角「建造房产」，或按 `B`：

1. 选择地块
2. 选择操作：建造小房子 / 升级为旅馆 / 拆除该地块
3. 选择红/绿旅馆（仅升级时启用）
4. 点击「执行」

## 备注

该 API 只负责 3D 放置和房子/旅馆状态展示，不包含地产所有权、租金、回合经济和存档逻辑。
