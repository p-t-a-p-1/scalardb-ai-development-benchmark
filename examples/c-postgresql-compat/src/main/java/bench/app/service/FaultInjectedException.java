package bench.app.service;

import bench.app.api.ApiException;

/** 障害注入による失敗（500 FAULT_INJECTED）。 */
public class FaultInjectedException extends ApiException {

  public FaultInjectedException() {
    super(500, "FAULT_INJECTED", "障害注入により失敗しました");
  }
}
