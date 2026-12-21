package pumpup.core.upload;

import module java.base;
import java.awt.image.BufferedImage;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.GcsObjectStore;
import pumpup.infra.config.properties.UploadProps;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`) for the upload lifecycle against the real `{projectId}-files`
/// GCS bucket and replica-set Mongo: store/read-back, signed-URL resolution (incl. an actual fetch), the
/// mixed-scheme item-view resolver (tenant-scoped), the sync extraction pass, and the orphan sweep. Blobs
/// created here are best-effort deleted in teardown.
@TestPropertySource(properties = "app.test.real-gcs=true")
class UploadServiceIntegrationTest extends BaseIntegrationTest {

  @Autowired
  UploadService uploadService;
  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  GcsObjectStore objectStore;
  @Autowired
  UploadProps props;
  @Autowired
  Clock clock;

  private static final byte[] PNG = mkPng();

  private static byte[] mkPng() {
    try {
      var out = new ByteArrayOutputStream();
      ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private Tenant tenant;
  private final List<String> createdPaths = new ArrayList<>();

  /// A tenant, authenticated for the store calls below.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
  }

  /// Deletes every blob path this test created — best-effort; the bucket lifecycle rule sweeps stragglers.
  @AfterEach
  void cleanup() {
    createdPaths.forEach(path -> {
      try {
        objectStore.delete(path);
      } catch (Exception ignored) {
        // best-effort — the bucket lifecycle rule sweeps anything we miss
      }
    });
  }

  /// A stored upload from the fixed [#PNG] fixture bytes.
  private Upload store(ObjectId tenantId) {
    return storeBytes(tenantId, PNG, "image/png");
  }

  /// Store arbitrary bytes, registering both the blob and its would-be extraction sibling for teardown.
  private Upload storeBytes(ObjectId tenantId, byte[] bytes, String contentType) {
    var upload = uploadService.store("test-user", new ByteArrayResource(bytes), contentType, bytes.length);
    createdPaths.add(upload.objectKey());
    createdPaths.add(upload.objectKey() + ".txt");
    return upload;
  }

  /// The extracted-text sibling's content, as UTF-8.
  private String readExtracted(Upload upload) {
    var extraction = Objects.requireNonNull(upload.extraction(), "extraction succeeded");
    return new String(objectStore.read(extraction.path()), StandardCharsets.UTF_8);
  }

  /// Storing an upload persists it READY with GCS-read-back size and checksum, the expected path
  /// shape, and an orphan deadline.
  @Test
  void storePersistsReadyUploadWithReadBackSnapshot() {
    var upload = store(tenant.id());

    assertEquals(PNG.length, upload.size(), "size read back from GCS");
    assertFalse(upload.checksum().isBlank(), "crc32c read back from GCS");
    assertTrue(upload.objectKey().matches("2024/01/15/[0-9a-f-]{36}"), upload.objectKey());
    assertEquals(clock.instant().plus(props.orphanTtl()), upload.expiresAt(), "orphan deadline = now + ttl");

    var persisted = uploadRepository.findById(upload.id()).orElseThrow();
    assertNull(persisted.owner(), "a new upload is unclaimed");
  }

  /// Resolving an upload mints a signed URL that actually serves the stored bytes.
  @Test
  void resolveMintsAWorkingSignedReadUrl() {
    var upload = store(tenant.id());

    var resolved = uploadService.resolve(upload);
    assertEquals(upload.id(), resolved.id());
    assertTrue(resolved.url().startsWith("https://"), resolved.url());
    assertEquals("image/png", resolved.contentType());
    assertEquals(PNG.length, resolved.size());

    assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
      var response = HttpClient.newHttpClient().send(
          HttpRequest.newBuilder(URI.create(resolved.url())).GET().build(),
          HttpResponse.BodyHandlers.ofByteArray());
      assertEquals(200, response.statusCode(), "signed URL resolves");
      assertArrayEquals(PNG, response.body(), "signed URL serves the stored bytes");
    });
  }

  /// The orphan sweep deletes an expired unattached upload — blob and extraction sibling — but keeps one with
  /// its deadline unset.
  @Test
  void sweepDeletesExpiredOrphanWithItsSiblingButKeepsAttached() throws IOException {
    var orphan = storeBytes(tenant.id(), mkPdfBytes("sweep me"), "application/pdf");
    var extraction = Objects.requireNonNull(orphan.extraction(), "extraction succeeded");
    uploadRepository.save(orphan.withExpiresAt(clock.instant().minus(Duration.ofDays(1))));

    var attached = store(tenant.id());
    uploadRepository.save(attached.withExpiresAt(null)); // unset deadline = the "keep" signal

    uploadService.sweepOrphans();

    assertTrue(uploadRepository.findById(orphan.id()).isEmpty(), "expired orphan doc deleted");
    assertFalse(objectStore.delete(orphan.objectKey()), "expired orphan blob already deleted by the sweep");
    assertFalse(objectStore.delete(extraction.path()), "extraction sibling already deleted by the sweep");
    assertTrue(uploadRepository.findById(attached.id()).isPresent(), "attached upload survives the sweep");
  }

  /// PDF and DOCX uploads extract their text to a `.txt` sibling blob.
  @Test
  void pdfAndDocxExtractToSiblingText() throws IOException {
    var pdf = storeBytes(tenant.id(), mkPdfBytes("Quarterly spend report for Acme"), "application/pdf");
    var extraction = Objects.requireNonNull(pdf.extraction(), "extraction succeeded");
    assertEquals(pdf.objectKey() + ".txt", extraction.path(), "sibling path = objectKey + .txt");
    assertFalse(extraction.checksum().isBlank(), "sibling crc32c recorded for the workspace mirror");
    assertNull(pdf.extractionError());
    assertTrue(readExtracted(pdf).contains("Quarterly spend report for Acme"), "pdf text extracted");

    var docx = storeBytes(tenant.id(), mkDocxBytes("Vendor onboarding checklist"),
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    assertTrue(readExtracted(docx).contains("Vendor onboarding checklist"), "docx text extracted");
  }

  /// An XLSX upload extracts one CSV-quoted section per sheet, prefixed by its sheet name.
  @Test
  void xlsxExtractsOneCsvSectionPerSheet() throws IOException {
    var upload = storeBytes(tenant.id(), mkXlsxBytes(), UploadExtractionService.XLSX);

    var text = readExtracted(upload);
    assertTrue(text.contains("## Costs"), "sheet name prefixes its section: " + text);
    assertTrue(text.contains("item,\"price, usd\""), "cell holding a comma is CSV-quoted: " + text);
    assertTrue(text.contains("widget,42"), "numeric cell formatted: " + text);
    assertTrue(text.contains("## Notes\nremember the follow-up"), "second sheet gets its own section: " + text);
  }

  /// An image upload extracts its format metadata as text, not OCR content.
  @Test
  void imageExtractsMetadataText() throws IOException {
    var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
    var out = new ByteArrayOutputStream();
    ImageIO.write(image, "png", out);

    var upload = storeBytes(tenant.id(), out.toByteArray(), "image/png");

    var text = readExtracted(upload);
    assertTrue(text.contains("image/png"), "metadata carries the detected format: " + text);
  }

  /// A zstd Parquet upload extracts its row count and schema from the footer, with no codec on the classpath.
  @Test
  void parquetExtractsRowCountAndSchema() throws IOException {
    var bytes = new ClassPathResource("upload/orders.parquet").getContentAsByteArray();

    var upload = storeBytes(tenant.id(), bytes, ContentTypes.PARQUET);

    assertNull(upload.extractionError());
    assertEquals("""
        rows: 3
        message root {
          optional byte_array region (STRING);
          optional double revenue;
        }""", readExtracted(upload));
  }

  /// A model-readable markdown upload round-trips its content type and bytes, and gets no extraction sibling.
  @Test
  void modelReadableTextUploadRoundTripsAndIsSkippedEntirely() {
    var md = "# Agent context\nplain text survives the trip".getBytes(StandardCharsets.UTF_8);
    var upload = storeBytes(tenant.id(), md, "text/markdown");

    assertEquals("text/markdown", upload.contentType(), "text types are allowlisted for agent context");
    assertArrayEquals(md, objectStore.read(upload.objectKey()), "read returns the stored bytes");
    assertNull(upload.extraction(), "no sibling for model-readable text");
    assertNull(upload.extractionError());
    assertFalse(objectStore.delete(upload.objectKey() + ".txt"), "no sibling object was written");
  }

  /// Any text type and XML are allowed, beyond the listed ones.
  @Test
  void anyTextTypeAndXmlAreAllowed() {
    var bytes = "<a>1</a>".getBytes(StandardCharsets.UTF_8);

    assertEquals("application/xml", storeBytes(tenant.id(), bytes, "application/xml").contentType());
    assertEquals("text/x-python", storeBytes(tenant.id(), bytes, "text/x-python").contentType());
  }

  /// An image whose bytes are another type is refused before anything is stored.
  @Test
  void anImageOfOtherBytesIsRefused() {
    var text = "plain text, not a png".getBytes(StandardCharsets.UTF_8);
    var resource = new ByteArrayResource(text);
    var before = uploadRepository.count();

    var e = assertThrows(ValidationException.class,
        () -> uploadService.store("test-user", resource, "image/png", text.length));

    assertEquals("Not a valid image/png image", e.getMessage());
    assertEquals(before, uploadRepository.count());
  }

  /// A PDF records its page count; a scanned one, with no text, keeps it beside the extraction error.
  @Test
  void aPdfRecordsItsPageCount() throws IOException {
    var upload = storeBytes(tenant.id(), mkPdfBytes("two words"), "application/pdf");
    var blank = storeBytes(tenant.id(), mkPdfBytes(""), "application/pdf");

    assertEquals(1, upload.pageCount());
    assertEquals(1, blank.pageCount());
    assertNotNull(blank.extractionError());
  }

  /// A corrupt file records its extraction error but the upload stays READY — extraction never gates attach.
  @Test
  void corruptFileRecordsExtractionErrorAndStaysReady() {
    var garbage = "PK\003\004 corrupt zip, not a real docx".getBytes(StandardCharsets.UTF_8);
    var upload = storeBytes(tenant.id(), garbage,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    assertNull(upload.extraction());
    assertNotNull(upload.extractionError(), "failure is recorded, never thrown");
    assertFalse(objectStore.delete(upload.objectKey() + ".txt"), "no sibling object was written");
  }

  /// A one-page PDF carrying `text` (PDFBox — same library Tika parses with, but via the write API).
  private static byte[] mkPdfBytes(String text) throws IOException {
    try (var doc = new PDDocument()) {
      var page = new PDPage();
      doc.addPage(page);
      try (var content = new PDPageContentStream(doc, page)) {
        content.beginText();
        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        content.newLineAtOffset(50, 700);
        content.showText(text);
        content.endText();
      }
      var out = new ByteArrayOutputStream();
      doc.save(out);
      return out.toByteArray();
    }
  }

  /// A one-paragraph docx carrying `text`.
  private static byte[] mkDocxBytes(String text) throws IOException {
    try (var doc = new XWPFDocument()) {
      doc.createParagraph().createRun().setText(text);
      var out = new ByteArrayOutputStream();
      doc.write(out);
      return out.toByteArray();
    }
  }

  /// A two-sheet xlsx — one cell holds a comma to exercise CSV quoting, one is numeric.
  private static byte[] mkXlsxBytes() throws IOException {
    try (var workbook = new XSSFWorkbook()) {
      var costs = workbook.createSheet("Costs");
      var header = costs.createRow(0);
      header.createCell(0).setCellValue("item");
      header.createCell(1).setCellValue("price, usd");
      var row = costs.createRow(1);
      row.createCell(0).setCellValue("widget");
      row.createCell(1).setCellValue(42);
      workbook.createSheet("Notes").createRow(0).createCell(0).setCellValue("remember the follow-up");
      var out = new ByteArrayOutputStream();
      workbook.write(out);
      return out.toByteArray();
    }
  }
}
