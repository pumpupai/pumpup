package pumpup.common.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;

import pumpup.core.ai.requests.StructuredRequestService;

/// Intermediary service used to hold cached versions of business logic to deal with
/// AOP proxy issues
@Slf4j
@RequiredArgsConstructor
@Service
public class CacheService {
  private final StructuredRequestService structuredRequestService;

  /*
  /// reference example for the @Cacheable pattern with a custom key — restore when caching is reintroduced.
  /// aiSummaries: string -> CompanySummarise.Response
  @Cacheable(cacheNames = "aiSummaries", key = "#company.id.toHexString()")
  public SummariseResponse getCompanySummarise(Company company) {
  
    var companyId = company.getId();
    log.info("Getting company summarise for {}", companyId);
  
    return structuredRequestService.summarizeCompany(company);
  }
   */
}
