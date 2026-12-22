package bench.app;

import com.scalar.db.api.Get;

/** 単一レコードの Get を組み立てる共通ヘルパ。 */
final class CatalogOrderGets {
  private CatalogOrderGets() {}

  static Get get(String namespace, String table, String column, String value) {
    return Get.newBuilder()
        .namespace(namespace)
        .table(table)
        .partitionKey(Tables.key(column, value))
        .build();
  }
}
