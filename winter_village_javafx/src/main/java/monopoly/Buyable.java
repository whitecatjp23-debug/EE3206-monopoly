/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Interface.java to edit this template
 */
package monopoly;

/**
 *
 * @author joe
 */
/**
 * 可被玩家擁有的地產抽象。
 *
 * <p>購買流程由 {@code PropertyMarket} 統一處理，避免付款、所有權轉移與
 * 破產判定分散在不同實作中。
 */
public interface Buyable {
    /** 回傳購買價格。 */
    int getPrice();

    /**
     * 依骰子點數計算應付租金。
     *
     * <p>無人持有或已抵押時回傳 0；鐵路與公用事業的租金會依持有人擁有的數量變動，
     * 街道的租金則依房屋／酒店等級與是否集滿整組計算。
     *
     * @param diceTotal 兩顆骰子的點數和
     * @return 應付租金
     */
    int calculateRent(int diceTotal);

    /** 回傳目前持有人；無人持有時回傳 null。 */
    Player getOwner();

    /** 判斷地產是否已被持有。 */
    default boolean isOwned() {
        return getOwner() != null;
    }
}
