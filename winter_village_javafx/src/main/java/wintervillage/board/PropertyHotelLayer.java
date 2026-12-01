package wintervillage.board;

import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Point3D;
import javafx.scene.Group;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import wintervillage.WinterVillageProfile;
import wintervillage.asset.ModelAssetLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runtime development layer for the standalone winter village board.
 *
 * <p>Each property tile follows the classic rule: 1–4 small green houses,
 * then a red or green hotel replaces all four houses. A different hotel style
 * can replace an existing hotel. The layer is presentation-only; ownership,
 * rents and turn rules remain outside it.</p>
 */
public final class PropertyHotelLayer {

    public static final int MAX_HOUSES = 4;

    private static final String HOUSE_ASSET_ID = "house_green_01";
    private static final int PROPERTY_TILE_SAMPLE = 1;
    private static final double HOTEL_TILE_FIT_FRACTION = 0.68;
    private static final double HOUSE_TILE_FIT_FRACTION = 0.36;

    private static final double[] ONE_HOUSE = {0.0};
    private static final double[] TWO_HOUSES = {-0.16, 0.16};
    private static final double[] THREE_HOUSES = {-0.26, 0.0, 0.26};
    private static final double[] FOUR_HOUSES = {-0.30, -0.10, 0.10, 0.30};

    private final Group layer = new Group();
    private final WinterVillageProfile profile;
    private final double boardScale;
    private final double tileTopY;
    private final Map<Integer, PropertyState> states = new HashMap<>();
    private final Map<HotelStyle, Double> hotelScales = new EnumMap<>(HotelStyle.class);
    private Double houseScale;

    public PropertyHotelLayer(Group parent, WinterVillageProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.boardScale = profile.boardWidth / MonopolyBoardModel.DESIGN_WIDTH;
        this.tileTopY = MonopolyBoardModel.tileTopY(profile.boardWidth, profile.boardY) + 0.003;
        layer.setId("PropertyHotelLayer");
        layer.setMouseTransparent(true);
        parent.getChildren().add(layer);
    }

    public Group getLayer() {
        return layer;
    }

    public int houseCountAt(int tileIndex) {
        PropertyState state = states.get(tileIndex);
        return state == null ? 0 : state.houses;
    }

    public HotelStyle hotelAt(int tileIndex) {
        PropertyState state = states.get(tileIndex);
        return state == null ? null : state.hotel;
    }

    public boolean isOccupied(int tileIndex) {
        PropertyState state = states.get(tileIndex);
        return state != null && (state.houses > 0 || state.hotel != null);
    }

    public int count() {
        int count = 0;
        for (PropertyState state : states.values()) {
            if (state.houses > 0 || state.hotel != null) {
                count++;
            }
        }
        return count;
    }

    public int hotelTileCount() {
        int count = 0;
        for (PropertyState state : states.values()) {
            if (state.hotel != null) {
                count++;
            }
        }
        return count;
    }

    public int totalHouses() {
        int total = 0;
        for (PropertyState state : states.values()) {
            total += state.houses;
        }
        return total;
    }

    /** Add one house; returns the new count (1–4). */
    public int addHouse(int tileIndex) {
        requireFxThread();
        PropertyState state = stateFor(tileIndex);
        if (state.hotel != null) {
            throw new IllegalStateException("该地块已有旅馆，请先拆除旅馆");
        }
        if (state.houses >= MAX_HOUSES) {
            throw new IllegalStateException("该地块已有 4 栋房子，请升级为旅馆");
        }
        state.houses++;
        rebuild(state);
        return state.houses;
    }

    /** Upgrade four houses to a hotel, or replace the hotel style. */
    public boolean upgradeToHotel(int tileIndex, HotelStyle style) {
        requireFxThread();
        Objects.requireNonNull(style, "style");
        PropertyState state = stateFor(tileIndex);
        if (state.hotel != null) {
            state.hotel = style;
            rebuild(state);
            return true;
        }
        if (state.houses < MAX_HOUSES) {
            throw new IllegalStateException(
                    "升级旅馆需要 4 栋房子，目前只有 " + state.houses + " 栋");
        }
        state.houses = 0;
        state.hotel = style;
        rebuild(state);
        return false;
    }

    /** Remove all houses/hotel from a tile. */
    public boolean clear(int tileIndex) {
        requireFxThread();
        PropertyState state = states.get(tileIndex);
        if (state == null || (state.houses == 0 && state.hotel == null)) {
            return false;
        }
        state.houses = 0;
        state.hotel = null;
        for (Group node : state.nodes) {
            layer.getChildren().remove(node);
        }
        state.nodes.clear();
        return true;
    }

    public void clear() {
        states.clear();
        layer.getChildren().clear();
    }

    private PropertyState stateFor(int tileIndex) {
        if (tileIndex < 0 || tileIndex >= BoardGeometry.TILES) {
            throw new IllegalArgumentException("Invalid tile index: " + tileIndex);
        }
        return states.computeIfAbsent(tileIndex, PropertyState::new);
    }

    private void rebuild(PropertyState state) {
        for (Group node : state.nodes) {
            layer.getChildren().remove(node);
        }
        state.nodes.clear();

        if (state.hotel != null) {
            Group hotel = instantiate(state.hotel.assetId());
            Bounds bounds = hotel.getBoundsInLocal();
            double scale = hotelScale(state.hotel, bounds);
            Group placed = place(hotel, scale, tileCenter(state.tileIndex), state.tileIndex,
                    "PropertyHotel_" + state.hotel.assetId() + "_tile_" + state.tileIndex);
            state.nodes.add(placed);
            layer.getChildren().add(placed);
            return;
        }

        if (state.houses == 0) {
            return;
        }

        Group housePrototype = instantiate(HOUSE_ASSET_ID);
        double scale = houseScale(housePrototype.getBoundsInLocal());
        double[] fractions = switch (state.houses) {
            case 1 -> ONE_HOUSE;
            case 2 -> TWO_HOUSES;
            case 3 -> THREE_HOUSES;
            default -> FOUR_HOUSES;
        };
        BoardGeometry.Side side = BoardGeometry.side(state.tileIndex);
        boolean longAxisX = side == BoardGeometry.Side.LEFT || side == BoardGeometry.Side.RIGHT;
        BoardGeometry.Rect rect = BoardGeometry.rect(state.tileIndex);
        double longEdge = (longAxisX ? rect.w() : rect.h()) * boardScale;
        Point3D center = tileCenter(state.tileIndex);

        for (int index = 0; index < state.houses; index++) {
            Group house = index == 0 ? housePrototype : instantiate(HOUSE_ASSET_ID);
            double offset = fractions[index] * longEdge;
            double x = center.getX() + (longAxisX ? offset : 0.0);
            double z = center.getZ() + (longAxisX ? 0.0 : offset);
            Group placed = place(house, scale, new Point3D(x, tileTopY, z), state.tileIndex,
                    "PropertyHouse_" + state.tileIndex + "_" + index);
            state.nodes.add(placed);
            layer.getChildren().add(placed);
        }
    }

    private Group place(Group model, double scale, Point3D center, int tileIndex, String id) {
        Group scaled = new Group(model);
        scaled.getTransforms().add(new Scale(scale, scale, scale, 0, 0, 0));
        Group rotated = new Group(scaled);
        rotated.getTransforms().add(new Rotate(yawFor(tileIndex), 0, 0, 0, Rotate.Y_AXIS));
        Group placed = new Group(rotated);
        placed.setId(id);
        placed.setTranslateX(center.getX());
        placed.setTranslateY(center.getY());
        placed.setTranslateZ(center.getZ());
        return placed;
    }

    private Group instantiate(String assetId) {
        Path path = resolveAsset(assetId);
        try {
            return ModelAssetLoader.instantiateBatched(path);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load property asset: " + path, e);
        }
    }

    private Path resolveAsset(String assetId) {
        String configured = System.getProperty("winter.village.hotels.root");
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured).toAbsolutePath().normalize().resolve(assetId + ".glb");
        }
        Path local = Path.of("assets", "hotels", assetId + ".glb");
        if (Files.isRegularFile(local)) {
            return local.toAbsolutePath().normalize();
        }
        Path fromRoot = Path.of("winter_village_javafx", "assets", "hotels", assetId + ".glb");
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot.toAbsolutePath().normalize();
        }
        return local.toAbsolutePath().normalize();
    }

    private double hotelScale(HotelStyle style, Bounds bounds) {
        Double cached = hotelScales.get(style);
        if (cached != null) {
            return cached;
        }
        double tileShort = Math.min(
                BoardGeometry.rect(PROPERTY_TILE_SAMPLE).w(),
                BoardGeometry.rect(PROPERTY_TILE_SAMPLE).h()) * boardScale;
        double scale = tileShort * HOTEL_TILE_FIT_FRACTION
                / Math.max(bounds.getWidth(), bounds.getDepth());
        hotelScales.put(style, scale);
        return scale;
    }

    private double houseScale(Bounds bounds) {
        if (houseScale != null) {
            return houseScale;
        }
        double tileShort = Math.min(
                BoardGeometry.rect(PROPERTY_TILE_SAMPLE).w(),
                BoardGeometry.rect(PROPERTY_TILE_SAMPLE).h()) * boardScale;
        houseScale = tileShort * HOUSE_TILE_FIT_FRACTION
                / Math.max(bounds.getWidth(), bounds.getDepth());
        return houseScale;
    }

    private Point3D tileCenter(int tileIndex) {
        double designX = BoardGeometry.centerX(tileIndex) - 470.0;
        double designZ = BoardGeometry.centerY(tileIndex) - 470.0;
        return new Point3D(
                profile.boardX + designX * boardScale,
                tileTopY,
                profile.boardZ + designZ * boardScale);
    }

    private double yawFor(int tileIndex) {
        BoardGeometry.Side side = BoardGeometry.side(tileIndex);
        return switch (side) {
            case BOTTOM -> 0.0;
            case TOP -> 180.0;
            case RIGHT -> 90.0;
            case LEFT -> -90.0;
            default -> {
                Point3D center = tileCenter(tileIndex);
                yield Math.toDegrees(Math.atan2(
                        center.getX() - profile.boardX,
                        center.getZ() - profile.boardZ));
            }
        };
    }

    private static void requireFxThread() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("PropertyHotelLayer must run on the JavaFX Application Thread");
        }
    }

    private static final class PropertyState {
        final int tileIndex;
        final List<Group> nodes = new ArrayList<>();
        int houses;
        HotelStyle hotel;

        PropertyState(int tileIndex) {
            this.tileIndex = tileIndex;
        }
    }

    public enum HotelStyle {
        RED("红色旅馆", "hotel_red_01"),
        GREEN("绿色旅馆", "hotel_green_01");

        private final String displayName;
        private final String assetId;

        HotelStyle(String displayName, String assetId) {
            this.displayName = displayName;
            this.assetId = assetId;
        }

        public String assetId() {
            return assetId;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }
}
