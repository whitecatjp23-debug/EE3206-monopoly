package monopoly.property;

import monopoly.BankruptcyException;
import monopoly.InsufficientFundsException;
import monopoly.InvalidActionException;
import monopoly.Player;

import java.util.Objects;

/**
 * 地產交易服務：買賣、抵押、贖回與收租。
 *
 * <p>這個服務是「地產」唯一會動到玩家金錢的地方，所有規則檢查都集中在這裡，
 * 因此 UI 只要呼叫這幾個方法，就不會出現「先扣錢才發現不能買」之類的不一致。
 *
 * <p>金錢沿用 {@link Player#decMoney(int)} / {@link Player#gainMoney(int)} 的整數餘額；
 * 若之後要改用實體鈔票，只要把 {@code Player} 的實作接到
 * {@code monopoly.economy.CashTransaction} 即可，這個服務不需要改。
 *
 * <p>租金規則（依官方）：
 * <ul>
 *   <li>街道：依房屋／酒店等級查表；空地且車主集滿整組時加倍；</li>
 *   <li>鐵路：依車主擁有的鐵路數 25／50／100／200；</li>
 *   <li>公用事業：骰數 ×4，擁有兩項時 ×10；</li>
 *   <li>抵押中、無人持有、地主自己踩到 → 不收租。</li>
 * </ul>
 *
 * <p><b>每一筆交易都是「全成或全不成」</b>：所有檢查在動任何狀態之前做完，
 * 狀態改動過程中若後半段失敗（例如玩家實作在更新資產清單時拋例外），
 * 前面的改動會一併還原。呼叫端因此不需要自己補救半套狀態。
 */
public final class PropertyMarket {

  /** 建立無狀態的交易服務。 */
  public PropertyMarket() {
  }

  /**
   * 判斷玩家現在能否購買此地產。
   *
   * @param buyer 想購買的玩家
   * @param property 目標地產
   * @return 地產尚未售出、未抵押，且玩家現金足夠時回傳 true
   */
  public boolean canBuy(Player buyer, Property property) {
    Objects.requireNonNull(buyer, "buyer");
    Objects.requireNonNull(property, "property");
    return !property.isOwned()
        && !property.isMortgaged()
        && !buyer.isBankrupt()
        && buyer.getBalance() >= property.getPurchasePrice();
  }

  /**
   * 購買地產：先扣款，成功後才轉移所有權。
   *
   * @param buyer 買家
   * @param property 目標地產
   * @return 實際付出的金額（等於購買價）
   * @throws InvalidActionException 地產已售出、已抵押，或買家已破產
   * @throws InsufficientFundsException 現金不足（此時不會扣款）
   * @throws BankruptcyException 玩家實作判定為破產時
   */
  public int buy(Player buyer, Property property)
      throws InvalidActionException, InsufficientFundsException, BankruptcyException {
    Objects.requireNonNull(buyer, "buyer");
    Objects.requireNonNull(property, "property");
    if (property.isOwned()) {
      throw new InvalidActionException(
          property.getName() + " 已由 " + property.getOwner().getName() + " 持有。");
    }
    if (property.isMortgaged()) {
      throw new InvalidActionException(property.getName() + " 處於抵押狀態，不能購買。");
    }
    if (buyer.isBankrupt()) {
      throw new InvalidActionException(buyer.getName() + " 已破產，不能再購買地產。");
    }

    int price = property.getPurchasePrice();
    if (buyer.getBalance() < price) {
      throw new InsufficientFundsException(price, buyer.getBalance());
    }
    return chargeAndOwn(buyer, property, price);
  }

  /**
   * 以指定價格把無人持有的地產賣給玩家（拍賣成交時使用）。
   *
   * <p>和 {@link #buy} 的差別只有兩點：成交價可以不是標價，
   * 且不檢查抵押（拍賣的商品一律是尚未售出的空地產）。
   *
   * @param buyer 得標玩家
   * @param property 目標地產
   * @param price 成交價格，不可為負數
   * @return 實際扣款金額
   * @throws InvalidActionException 地產已被持有，或買家已破產
   * @throws InsufficientFundsException 現金不足（此時不會扣款）
   * @throws BankruptcyException 玩家實作判定為破產時
   */
  public int award(Player buyer, Property property, int price)
      throws InvalidActionException, InsufficientFundsException, BankruptcyException {
    Objects.requireNonNull(buyer, "buyer");
    Objects.requireNonNull(property, "property");
    if (price < 0) {
      throw new IllegalArgumentException("成交價格不可為負數。");
    }
    if (property.isOwned()) {
      throw new InvalidActionException(
          property.getName() + " 已由 " + property.getOwner().getName() + " 持有，不能再拍賣。");
    }
    if (buyer.isBankrupt()) {
      throw new InvalidActionException(buyer.getName() + " 已破產，不能再取得地產。");
    }
    if (buyer.getBalance() < price) {
      throw new InsufficientFundsException(price, buyer.getBalance());
    }
    return chargeAndOwn(buyer, property, price);
  }

  /**
   * 把地產從一位玩家轉給另一位玩家，不涉及金錢（交易成立後使用）。
   *
   * <p>抵押狀態會跟著地產一起轉移，因為抵押是「地產」的狀態而不是「人」的狀態。
   *
   * @param from 原持有人
   * @param to 新持有人
   * @param property 目標地產
   * @throws InvalidActionException 原持有人並沒有這筆地產，或新持有人已破產
   */
  public void transfer(Player from, Player to, Property property) throws InvalidActionException {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
    Objects.requireNonNull(property, "property");
    if (!property.isOwnedBy(from)) {
      throw new InvalidActionException("只有持有人可以轉讓 " + property.getName() + "。");
    }
    if (to.isBankrupt()) {
      throw new InvalidActionException(to.getName() + " 已破產，不能接收地產。");
    }
    PropertyState state = stateOf(property);
    boolean fromHadProperty = from.getOwnedProperties().contains(property);
    boolean toHadProperty = to.getOwnedProperties().contains(property);
    try {
      from.removeProperty(property);
      state.changeOwner(to);
      to.addProperty(property);
    } catch (RuntimeException failure) {
      restoreMembership(to, property, toHadProperty, failure);
      try {
        state.changeOwner(from);
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      restoreMembership(from, property, fromHadProperty, failure);
      throw failure;
    }
  }

  /**
   * 把地產強制收歸銀行（破產清算使用）。
   *
   * <p>會先拆掉所有建築再清除抵押，最後移除持有人；不退款，因為破產玩家的資產本來就歸銀行。
   *
   * @param property 要被收回的地產
   */
  public void repossess(Property property) {
    Objects.requireNonNull(property, "property");
    // Check required state capability before dismantling any buildings.
    PropertyState state = stateOf(property);
    Player owner = property.getOwner();
    int previousLevel = property instanceof AbstractDevelopableProperty developable
        ? developable.getBuildingLevel().getLevel() : 0;
    boolean previousMortgage = property.isMortgaged();
    boolean removedOwner = false;
    try {
    if (property instanceof AbstractDevelopableProperty developable) {
      // 破產清算不看平均拆除規則，直接把建築清空。
      while (developable.getBuildingLevel() != BuildingLevel.NONE) {
        developable.sellBuilding();
      }
    }
    state.changeMortgageState(false);
    state.changeOwner(null);
    if (owner != null) {
      owner.removeProperty(property);
      removedOwner = true;
    }
    } catch (RuntimeException failure) {
      try {
        state.changeOwner(owner);
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      try {
        state.changeMortgageState(previousMortgage);
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      if (property instanceof AbstractDevelopableProperty developable) {
        try {
          developable.restoreBuildingLevel(previousLevel);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      if (removedOwner && owner != null) {
        try {
          owner.addProperty(property);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      throw failure;
    }
  }

  /**
   * 把地產還原成存檔記錄的狀態。
   *
   * <p><b>只供讀檔使用。</b>存檔記錄的是「當時的持有人、抵押與建築等級」，
   * 不是一次合法交易；因此這裡不檢查集滿整組、平均建造或付款，
   * 只負責把模型寫回存檔的內容。正常流程請走 {@link #buy}、
   * {@link PropertyDevelopment}、{@link #mortgage} 等方法。
   *
   * @param owner 存檔中的持有人；{@code null} 表示無人持有
   * @param property 要還原的地產
   * @param mortgaged 是否處於抵押狀態
   * @param buildingLevel 建築等級（0～5）；非可建造地產必須為 0
   * @throws IllegalArgumentException 建築等級超出範圍，或把建築寫到不可建造的地產上
   */
  public void restore(Player owner, Property property, boolean mortgaged, int buildingLevel) {
    Objects.requireNonNull(property, "property");
    if (buildingLevel < 0 || buildingLevel > BuildingLevel.HOTEL.getLevel()) {
      throw new IllegalArgumentException("建築等級必須介於 0～5。");
    }
    boolean developable = property instanceof AbstractDevelopableProperty;
    if (!developable && buildingLevel != 0) {
      throw new IllegalArgumentException(property.getName() + " 不能有建築等級 " + buildingLevel + "。");
    }
    Player previous = property.getOwner();
    PropertyState state = stateOf(property);
    int previousLevel = property instanceof AbstractDevelopableProperty developableProperty
        ? developableProperty.getBuildingLevel().getLevel() : 0;
    boolean previousMortgage = property.isMortgaged();
    boolean removedPrevious = false;
    boolean ownerChangeAttempted = false;
    boolean addedOwner = false;
    try {
      if (property instanceof AbstractDevelopableProperty target) {
        target.restoreBuildingLevel(buildingLevel);
      }
      if (previous != null && previous != owner) {
        previous.removeProperty(property);
        removedPrevious = true;
      }
      state.changeMortgageState(mortgaged);
      ownerChangeAttempted = true;
      state.changeOwner(owner);
      if (owner != null && owner != previous) {
        addedOwner = true;
        owner.addProperty(property);
      }
    } catch (RuntimeException failure) {
      if (addedOwner && owner != null) {
        try {
          owner.removeProperty(property);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      if (ownerChangeAttempted) {
        try {
          state.changeOwner(previous);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      try {
        state.changeMortgageState(previousMortgage);
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      if (removedPrevious && previous != null) {
        try {
          previous.addProperty(property);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      if (property instanceof AbstractDevelopableProperty target) {
        try {
          target.restoreBuildingLevel(previousLevel);
        } catch (RuntimeException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
      }
      throw failure;
    }
  }

  /**
   * 把地產轉給買家並扣款，任何一步失敗都會把先前的改動還原。
   *
   * @param buyer 買家
   * @param property 目標地產
   * @param price 成交價格
   * @return 實際扣款金額
   * @throws InsufficientFundsException 現金不足（此時不會扣款）
   * @throws BankruptcyException 玩家實作判定為破產時
   */
  private static int chargeAndOwn(Player buyer, Property property, int price)
      throws InsufficientFundsException, BankruptcyException {
    // 先把所有狀態改完，再扣款；扣款失敗就全部還原。
    PropertyState state = stateOf(property);
    Player previous = property.getOwner();
    boolean wasListed = buyer.getOwnedProperties().contains(property);
    state.changeOwner(buyer);
    try {
      buyer.addProperty(property);
    } catch (RuntimeException failure) {
      try {
        state.changeOwner(previous);
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
      restoreMembership(buyer, property, wasListed, failure);
      throw failure;
    }
    try {
      buyer.decMoney(price);
    } catch (InsufficientFundsException | BankruptcyException failure) {
      rollbackPurchase(buyer, property, state, previous, wasListed, failure);
      throw failure;
    } catch (RuntimeException failure) {
      rollbackPurchase(buyer, property, state, previous, wasListed, failure);
      throw failure;
    }
    return price;
  }

  /**
   * 收取租金：付款方付錢給地產持有人。
   *
   * <p>無人持有、地主自己踩到、地產抵押中時不收取，回傳 0。
   *
   * @param payer 踩到地產的玩家
   * @param property 踩到的地產
   * @param diceTotal 兩顆骰子的點數和（公用事業會用到）
   * @return 實際支付的租金；不需要付款時為 0
   * @throws InsufficientFundsException 付款方現金不足（此時不會扣款，規則層可改走抵押或破產流程）
   * @throws BankruptcyException 玩家實作判定為破產時
   */
  public int payRent(Player payer, Property property, int diceTotal)
      throws InsufficientFundsException, BankruptcyException {
    Objects.requireNonNull(payer, "payer");
    Objects.requireNonNull(property, "property");
    if (diceTotal < 0) {
      throw new IllegalArgumentException("骰子點數不可為負數。");
    }
    Player owner = property.getOwner();
    if (owner == null || owner.equals(payer) || property.isMortgaged()) {
      return 0;
    }

    int rent = property.calculateRent(diceTotal);
    if (rent <= 0) {
      return 0;
    }
    // 先扣款再入帳；入帳失敗時把租金還給付款方，避免錢憑空消失。
    payer.decMoney(rent);
    try {
      owner.gainMoney(rent);
    } catch (RuntimeException failure) {
      payer.gainMoney(rent);
      throw failure;
    }
    return rent;
  }

  /**
   * 判斷玩家現在能否抵押此地產。
   *
   * <p>官方規則：地產上有房屋或酒店時不能抵押，必須先拆除建築；
   * 因此街道必須先透過 {@link PropertyDevelopment#sellBuilding} 清空。
   *
   * @param owner 持有人
   * @param property 目標地產
   */
  public boolean canMortgage(Player owner, Property property) {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    return property.isOwnedBy(owner)
        && !property.isMortgaged()
        && !hasBuildings(property);
  }

  /**
   * 抵押地產，向銀行換取現金（購買價的一半）。
   *
   * @param owner 持有人
   * @param property 目標地產
   * @return 取得的金額
   * @throws InvalidActionException 不是持有人、已抵押，或地產上還有建築
   */
  public int mortgage(Player owner, Property property) throws InvalidActionException {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    if (!property.isOwnedBy(owner)) {
      throw new InvalidActionException("只有持有人可以抵押 " + property.getName() + "。");
    }
    if (property.isMortgaged()) {
      throw new InvalidActionException(property.getName() + " 已經抵押。");
    }
    if (hasBuildings(property)) {
      throw new InvalidActionException(property.getName() + " 上還有建築，必須先拆除。");
    }

    int value = property.getMortgageValue();
    PropertyState state = stateOf(property);
    // 先標記抵押再入帳；入帳失敗就把抵押狀態還原，避免「抵押了卻沒拿到錢」。
    state.changeMortgageState(true);
    try {
      owner.gainMoney(value);
    } catch (RuntimeException failure) {
      state.changeMortgageState(false);
      throw failure;
    }
    return value;
  }

  /**
   * 判斷玩家現在能否贖回地產。
   *
   * @param owner 持有人
   * @param property 目標地產
   */
  public boolean canUnmortgage(Player owner, Property property) {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    return property.isOwnedBy(owner) && property.isMortgaged();
  }

  /**
   * 贖回地產：支付抵押金加上一成利息。
   *
   * @param owner 持有人
   * @param property 目標地產
   * @return 實際支付的金額
   * @throws InvalidActionException 不是持有人，或地產不在抵押狀態
   * @throws InsufficientFundsException 現金不足（此時地產維持抵押）
   * @throws BankruptcyException 玩家實作判定為破產時
   */
  public int unmortgage(Player owner, Property property)
      throws InvalidActionException, InsufficientFundsException, BankruptcyException {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    if (!property.isOwnedBy(owner)) {
      throw new InvalidActionException("只有持有人可以贖回 " + property.getName() + "。");
    }
    if (!property.isMortgaged()) {
      throw new InvalidActionException(property.getName() + " 並未抵押。");
    }

    int cost = property.getUnmortgageCost();
    PropertyState state = stateOf(property);
    // 先付款，成功後才解除抵押；解除失敗時把錢退回去，地產維持抵押。
    owner.decMoney(cost);
    try {
      state.changeMortgageState(false);
    } catch (RuntimeException failure) {
      owner.gainMoney(cost);
      throw failure;
    }
    return cost;
  }

  /**
   * 判斷玩家現在能否把地產賣回銀行。
   *
   * <p><b>這是選用規則，不是官方規則。</b>官方只有「抵押換一半現金」與「拆屋退一半建造費」，
   * 破產時地產由銀行拍賣。這裡提供直接賣回銀行，是為了讓破產清算時能一次把資產變現；
   * 若要嚴格照官方規則，請改用 {@link #mortgage(Player, Property)}。
   *
   * @param owner 持有人
   * @param property 目標地產
   */
  public boolean canSellToBank(Player owner, Property property) {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    return property.isOwnedBy(owner) && !hasBuildings(property);
  }

  /**
   * 把地產賣回銀行，取回購買價的一半（選用規則，見 {@link #canSellToBank}）。
   *
   * <p>賣出後地產回到無人持有的狀態；若原本在抵押中，抵押狀態會一併清除，
   * 因為抵押關係是「持有人欠銀行」，持有人消失後就不再存在。
   *
   * @param owner 持有人
   * @param property 目標地產
   * @return 實際取回的金額（購買價的一半，無條件捨去）
   * @throws InvalidActionException 不是持有人，或地產上還有建築
   */
  public int sellToBank(Player owner, Property property) throws InvalidActionException {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(property, "property");
    if (!property.isOwnedBy(owner)) {
      throw new InvalidActionException("只有持有人可以把 " + property.getName() + " 賣回銀行。");
    }
    if (hasBuildings(property)) {
      throw new InvalidActionException(property.getName() + " 上還有建築，必須先拆除。");
    }

    int refund = property.getPurchasePrice() / 2;
    PropertyState state = stateOf(property);
    boolean wasMortgaged = property.isMortgaged();
    // 先移除資產與持有人，再入帳；入帳失敗就全部還原。
    owner.removeProperty(property);
    state.changeOwner(null);
    state.changeMortgageState(false);
    try {
      owner.gainMoney(refund);
    } catch (RuntimeException failure) {
      state.changeOwner(owner);
      state.changeMortgageState(wasMortgaged);
      owner.addProperty(property);
      throw failure;
    }
    return refund;
  }

  private static void rollbackPurchase(Player buyer, Property property, PropertyState state,
                                       Player previous, boolean wasListed, Exception failure) {
    if (failure instanceof RuntimeException runtimeFailure) {
      restoreMembership(buyer, property, wasListed, runtimeFailure);
    } else {
      try {
        if (buyer.getOwnedProperties().contains(property) != wasListed) {
          if (wasListed) buyer.addProperty(property);
          else buyer.removeProperty(property);
        }
      } catch (RuntimeException rollbackFailure) {
        failure.addSuppressed(rollbackFailure);
      }
    }
    try {
      state.changeOwner(previous);
    } catch (RuntimeException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  /** 將玩家資產清單恢復為交易前的成員狀態。 */
  private static void restoreMembership(Player player, Property property, boolean shouldContain,
                                        RuntimeException failure) {
    boolean contains = player.getOwnedProperties().contains(property);
    if (contains == shouldContain) return;
    try {
      if (shouldContain) {
        player.addProperty(property);
      } else {
        player.removeProperty(property);
      }
    } catch (RuntimeException rollbackFailure) {
      failure.addSuppressed(rollbackFailure);
    }
  }

  /** 取得交易服務可用的地產狀態操作能力。 */
  private static PropertyState stateOf(Property property) {
    if (!(property instanceof PropertyState state)) {
      throw new IllegalArgumentException("地產未提供交易狀態操作能力。");
    }
    return state;
  }

  /**
   * 判斷這筆地產是否還有房屋或酒店。
   *
   * @param property 要檢查的地產
   */
  private static boolean hasBuildings(Property property) {
    return property instanceof Developable developable
        && developable.getBuildingLevel() != BuildingLevel.NONE;
  }
}
