package bench.app;

import com.scalar.db.api.DistributedTransactionManager;
import com.scalar.db.service.TransactionFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

/** ScalarDB Cluster に接続する DistributedTransactionManager を作る（scalardb.properties を読む）。 */
@Configuration
public class ScalarDbConfig {

  @Bean(destroyMethod = "close")
  DistributedTransactionManager distributedTransactionManager(
      @Value("${bench.scalardb.config}") Resource config) throws IOException {
    Properties props = new Properties();
    try (InputStream in = config.getInputStream()) {
      props.load(in);
    }
    return TransactionFactory.create(props).getTransactionManager();
  }
}
