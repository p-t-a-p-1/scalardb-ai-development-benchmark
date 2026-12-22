package bench.app;

import com.scalar.db.io.Key;

/** 名前空間・テーブル名（api-contract.md 5章）と、Get 用のヘルパ。 */
final class Tables {
  private Tables() {}

  static final String ORDER_DB = "order_db";
  static final String INVENTORY_DB = "inventory_db";

  static final String ORDERS = "orders";
  static final String ORDER_ITEMS = "order_items";
  static final String ORDER_REQUESTS = "order_requests";
  static final String PRODUCTS = "products";
  static final String STOCKS = "stocks";

  static Key key(String column, String value) {
    return new Key(column, value);
  }
}
