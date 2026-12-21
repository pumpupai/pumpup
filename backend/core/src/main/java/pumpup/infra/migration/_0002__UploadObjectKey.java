package pumpup.infra.migration;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import io.flamingock.api.annotations.Apply;
import io.flamingock.api.annotations.Change;
import io.flamingock.api.annotations.Rollback;
import io.flamingock.api.annotations.TargetSystem;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import pumpup.domain.data.Upload;
import pumpup.infra.config.FlamingockConfig;

/// Renames the stored `upload.gcsPath` to the store-neutral `objectKey`.
@Slf4j
@TargetSystem(id = FlamingockConfig.MONGO_TARGET)
@Change(id = "pu-002-upload-object-key", author = "pumpup")
public class _0002__UploadObjectKey {

  @Apply
  public void apply(MongoTemplate mongoTemplate) {
    var renamed = mongoTemplate.updateMulti(Query.query(Criteria.where("gcsPath").exists(true)),
        new Update().rename("gcsPath", "objectKey"), Upload.class);
    log.info("Renamed gcsPath to objectKey on {} uploads", renamed.getModifiedCount());
  }

  @Rollback
  public void rollback(MongoTemplate mongoTemplate) {
    mongoTemplate.updateMulti(Query.query(Criteria.where("objectKey").exists(true)),
        new Update().rename("objectKey", "gcsPath"), Upload.class);
  }
}
