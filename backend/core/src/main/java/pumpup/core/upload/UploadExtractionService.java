package pumpup.core.upload;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.PagedText;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import dev.hardwood.InputFile;
import dev.hardwood.reader.ParquetFileReader;

import pumpup.domain.data.Upload;
import pumpup.infra.blob.ObjectStore;

/// Sync text-extraction pass inside [UploadService#store], before the doc insert: office/pdf → Tika text (and a
/// PDF's page count), xlsx → per-sheet CSV, Parquet → row count and schema, images → metadata. The result lands as
/// the immutable sibling object `{objectKey}.txt`; model-readable text types are skipped (the raw bytes ARE the text);
/// failure stamps
/// `extractionError` and never blocks the upload.
@Slf4j
@Service
@RequiredArgsConstructor
public class UploadExtractionService {

  static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  private final ObjectStore objectStore;

  /// Extract `content` for the not-yet-inserted `upload`: returns it stamped with the sibling path (and a PDF's
  /// page count) on success or the failure message on error; model-readable text passes through untouched.
  public Upload runExtraction(Upload upload, Resource content) {
    if (ContentTypes.isText(upload.contentType()))
      return upload;
    try {
      var extracted = mkExtracted(upload.contentType(), content);
      // a scanned PDF has no text but keeps its page count: the assistant sends it to the model as it is
      var counted = upload.withPageCount(extracted.pageCount());
      return switch (extracted.text().isBlank()) {
        case true -> {
          log.warn("No text extracted for upload at {} ({})", upload.objectKey(), upload.contentType());
          yield counted.withExtractionError("No text extracted (scanned or empty document?)");
        }
        case false -> storeText(counted, extracted.text());
      };
    } catch (Exception ex) {
      log.warn("Extraction failed for upload at {} ({})", upload.objectKey(), upload.contentType(), ex);
      return upload.withExtractionError(Objects.toString(ex.getMessage(), ex.getClass().getName()));
    }
  }

  /// `upload` stamped with its extracted `text`, stored as the sibling `{objectKey}.txt`.
  private Upload storeText(Upload upload, String text) {
    var extractedPath = upload.objectKey() + ".txt";
    var bytes = text.getBytes(StandardCharsets.UTF_8);
    var stored = objectStore.store(extractedPath, new ByteArrayInputStream(bytes), "text/plain", bytes.length);
    log.info("Extracted upload at {} ({}) to {} ({} chars)", upload.objectKey(), upload.contentType(),
        extractedPath, text.length());
    return upload.withExtraction(new Upload.Extraction(extractedPath, stored.crc32c()));
  }

  /// The text extracted from an upload, and its page count when it is a PDF.
  private record Extracted(String text, @Nullable Integer pageCount) {
  }

  /// Dispatch on content type: xlsx → per-sheet CSV, Parquet → row count and schema, image → metadata, PDF → Tika
  /// text and page count, everything else → Tika text.
  private static Extracted mkExtracted(String contentType, Resource content) throws Exception {
    return switch (contentType) {
      case XLSX -> new Extracted(mkSheetCsv(content), null);
      case ContentTypes.PARQUET -> new Extracted(mkParquetSchemaText(content), null);
      case String ct when ct.startsWith("image/") -> new Extracted(mkImageMetadataText(content), null);
      case ContentTypes.PDF -> mkPdfText(content);
      default -> new Extracted(mkTikaText(content), null);
    };
  }

  /// One CSV section per sheet, prefixed with the sheet name (POI reads the grid — Tika's default xlsx
  /// text is unescaped tab-flattening; Commons CSV owns quoting). Formula cells yield their cached value.
  private static String mkSheetCsv(Resource content) throws IOException {
    var out = new StringWriter();
    var formatter = new DataFormatter();
    formatter.setUseCachedValuesForFormulaCells(true);
    var format = CSVFormat.DEFAULT.builder().setRecordSeparator('\n').get();
    try (var workbook = new XSSFWorkbook(content.getInputStream());
        var printer = new CSVPrinter(out, format)) {
      for (var sheet : workbook) {
        out.append("## ").append(sheet.getSheetName()).append('\n');
        for (var row : sheet) {
          var cells = IntStream.range(0, row.getLastCellNum())
              .mapToObj(i -> formatter.formatCellValue(row.getCell(i)))
              .toList();
          printer.printRecord(cells);
        }
        out.append('\n');
      }
    }
    return out.toString().stripTrailing();
  }

  /// A Parquet file's row count and schema, from its footer (Tika has no Parquet parser).
  private static String mkParquetSchemaText(Resource content) throws IOException {
    var file = InputFile.of(ByteBuffer.wrap(content.getContentAsByteArray()));
    try (var reader = ParquetFileReader.open(file)) {
      return "rows: %d\n%s".formatted(reader.getFileMetaData().numRows(), reader.getFileSchema());
    }
  }

  /// Image metadata (format, dimensions, EXIF) as `name: value` lines — native understanding is
  /// `readAttachment`'s job, so no OCR/captioning here.
  private static String mkImageMetadataText(Resource content) throws Exception {
    var metadata = new Metadata();
    try (var in = TikaInputStream.get(content.getInputStream())) {
      new AutoDetectParser().parse(in, new BodyContentHandler(-1), metadata, new ParseContext());
    }
    return Arrays.stream(metadata.names()).sorted()
        .map(name -> "%s: %s".formatted(name, String.join(", ", metadata.getValues(name))))
        .collect(Collectors.joining("\n"));
  }

  /// A PDF's Tika text and page count; Tika's own parser, as `TikaDocumentReader` drops the metadata.
  private static Extracted mkPdfText(Resource content) throws Exception {
    var metadata = new Metadata();
    var handler = new BodyContentHandler(-1);
    try (var in = TikaInputStream.get(content.getInputStream())) {
      new AutoDetectParser().parse(in, handler, metadata, new ParseContext());
    }
    return new Extracted(handler.toString(), metadata.getInt(PagedText.N_PAGES));
  }

  /// Plain Tika extraction (docx, …) — reader stage only; a future RAG pass bolts its splitter on here.
  private static String mkTikaText(Resource content) {
    var reader = new TikaDocumentReader(content);
    return reader.get().stream().map(Document::getText).collect(Collectors.joining("\n"));
  }
}
