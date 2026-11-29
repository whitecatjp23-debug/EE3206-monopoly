package wintervillage.board;

import javafx.scene.paint.Color;
import monopoly.board.Board;
import monopoly.board.BoardFactory;
import monopoly.board.tile.ChanceTile;
import monopoly.board.tile.CommunityChestTile;
import monopoly.board.tile.FreeParkingTile;
import monopoly.board.tile.GoTile;
import monopoly.board.tile.GoToJailTile;
import monopoly.board.tile.JailTile;
import monopoly.board.tile.TaxTile;
import monopoly.board.tile.Tile;
import monopoly.property.Property;
import monopoly.property.type.RailroadProperty;
import monopoly.property.type.StreetProperty;
import monopoly.property.type.UtilityProperty;

import java.util.Objects;

/**
 * 棋盤格的顯示快照：名稱、類型、色帶與價格。
 *
 * <p>名稱、類型與價格全部由規則層的 {@link BoardFactory} 產生，這裡不再自行維護
 * 第二份棋盤資料；因此 3D 棋盤顯示的格子一定和 {@code monopoly.board} 的規則棋盤、
 * 以及 HUD 的地契資料是同一份。
 *
 * <p>只有「顏色」留在這一層：規則層的地產只描述組別名稱（{@code Brown}、{@code Railroad} …），
 * 實際色碼屬於呈現細節，不應混進規則模型。
 */
public final class TileDef {

    private final int index;
    private final String name;
    private final TileType type;
    private final Color color;
    private final int price;

    /**
     * 建立單一格子的顯示快照。
     *
     * @param index 棋盤索引（0～39）
     * @param name 格子顯示名稱
     * @param type 格子的語意類型
     * @param color 色帶或強調色
     * @param price 購買價格；非地產格為 0（稅款格為應繳金額）
     */
    private TileDef(int index, String name, TileType type, Color color, int price) {
        this.index = index;
        this.name = name;
        this.type = type;
        this.color = color;
        this.price = price;
    }

    /** 回傳格子索引（0～39）。 */
    public int index() {
        return index;
    }

    /** 回傳格子顯示名稱。 */
    public String name() {
        return name;
    }

    /** 回傳格子的語意類型。 */
    public TileType type() {
        return type;
    }

    /** 回傳地產的色帶顏色；非街道格為該類型的強調色。 */
    public Color color() {
        return color;
    }

    /** 回傳購買價格；非地產格為 0。 */
    public int price() {
        return price;
    }

    // ------------------------------------------------------------------
    // 由規則層棋盤建立的快照
    // ------------------------------------------------------------------

    /** 由規則棋盤換算出來的 40 格快照，第一次使用時建立並重複使用。 */
    private static TileDef[] snapshot;

    /**
     * 回傳整副棋盤的顯示快照。
     *
     * <p>資料來源是 {@link BoardFactory#createWinterVillageBoard()}，因此名稱、價格與
     * 格子類型都與規則層完全一致。回傳的是副本，呼叫端修改不會影響快取。
     *
     * @return 索引 0～39 的 40 個格子
     */
    public static TileDef[] all() {
        if (snapshot == null) {
            snapshot = buildSnapshot();
        }
        return snapshot.clone();
    }

    /** 走訪規則棋盤的 40 格，逐格轉成顯示快照。 */
    private static TileDef[] buildSnapshot() {
        Board board = BoardFactory.createWinterVillageBoard();
        TileDef[] defs = new TileDef[Board.TILE_COUNT];
        for (int index = 0; index < Board.TILE_COUNT; index++) {
            Tile tile = board.getTile(index);
            Property property = board.getPropertyAt(index);
            defs[index] = property == null
                    ? fromEventTile(tile)
                    : fromPropertyTile(index, tile, property);
        }
        return defs;
    }

    /**
     * 把地產格轉成顯示快照：街道、鐵路與公用事業各自對應一種 {@link TileType}。
     *
     * @param index 棋盤索引
     * @param tile 規則層的格子（提供顯示名稱）
     * @param property 該格的地產（提供價格與組別）
     */
    private static TileDef fromPropertyTile(int index, Tile tile, Property property) {
        Objects.requireNonNull(property, "property");
        TileType type;
        Color color;
        if (property instanceof StreetProperty) {
            type = TileType.PROPERTY;
            color = streetColor(property.getGroup().getName());
        } else if (property instanceof RailroadProperty) {
            type = TileType.RAILROAD;
            color = RAIL;
        } else if (property instanceof UtilityProperty) {
            type = TileType.UTILITY;
            color = UTIL;
        } else {
            throw new IllegalStateException("未支援的地產類型：" + property.getClass().getName());
        }
        return new TileDef(index, tile.getName(), type, color, property.getPurchasePrice());
    }

    /**
     * 把事件格轉成顯示快照。
     *
     * <p>稅款格的 {@code price} 填入應繳金額，讓棋盤上的稅格直接顯示稅額；
     * 其餘事件格為 0。
     *
     * @param tile 規則層的格子
     */
    private static TileDef fromEventTile(Tile tile) {
        Objects.requireNonNull(tile, "tile");
        int index = tile.getIndex();
        String name = tile.getName();
        if (tile instanceof GoTile) {
            return new TileDef(index, name, TileType.GO, CORNER, 0);
        }
        if (tile instanceof ChanceTile) {
            return new TileDef(index, name, TileType.CHANCE, CHANCE, 0);
        }
        if (tile instanceof CommunityChestTile) {
            return new TileDef(index, name, TileType.COMMUNITY, COMMUNITY, 0);
        }
        if (tile instanceof TaxTile tax) {
            return new TileDef(index, name, TileType.TAX, UTIL, tax.getAmount());
        }
        if (tile instanceof JailTile) {
            return new TileDef(index, name, TileType.JAIL, CORNER, 0);
        }
        if (tile instanceof FreeParkingTile) {
            return new TileDef(index, name, TileType.FREE_PARKING, CORNER, 0);
        }
        if (tile instanceof GoToJailTile) {
            return new TileDef(index, name, TileType.GO_TO_JAIL, CORNER, 0);
        }
        throw new IllegalStateException("未支援的格子類型：" + tile.getClass().getName());
    }

    // ------------------------------------------------------------------
    // 顏色（純呈現，不屬於規則模型）
    // ------------------------------------------------------------------

    /** 把十六進位色碼轉成 JavaFX 顏色。 */
    private static Color c(String hex) {
        return Color.web(hex);
    }

    private static final Color BROWN = c("#8D5B3F");
    private static final Color LIGHT_BLUE = c("#A5D8F3");
    private static final Color PINK = c("#D85B96");
    private static final Color ORANGE = c("#F28C28");
    private static final Color RED = c("#E0343E");
    private static final Color YELLOW = c("#F4D03F");
    private static final Color GREEN = c("#2E9E5B");
    private static final Color DARK_BLUE = c("#1F4E9C");
    private static final Color RAIL = c("#3E3A39");
    private static final Color UTIL = c("#BFC3C9");
    private static final Color CHANCE = c("#E8871E");
    private static final Color COMMUNITY = c("#2E86C1");
    private static final Color CORNER = c("#3E8E5A");

    /**
     * 依規則層的組別名稱取得街道色帶顏色。
     *
     * @param groupName {@code PropertyGroup} 的名稱，例如 {@code Brown}、{@code Light Blue}
     * @throws IllegalArgumentException 出現未知組別時，避免棋盤悄悄顯示成同一個顏色
     */
    private static Color streetColor(String groupName) {
        return switch (groupName) {
            case "Brown" -> BROWN;
            case "Light Blue" -> LIGHT_BLUE;
            case "Pink" -> PINK;
            case "Orange" -> ORANGE;
            case "Red" -> RED;
            case "Yellow" -> YELLOW;
            case "Green" -> GREEN;
            case "Dark Blue" -> DARK_BLUE;
            default -> throw new IllegalArgumentException("未知的街道組別：" + groupName);
        };
    }
}
