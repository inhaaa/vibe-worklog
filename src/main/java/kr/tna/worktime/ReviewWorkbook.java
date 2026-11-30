package kr.tna.worktime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Minimal review-only OOXML workbook; all user-provided strings are text cells. */
public final class ReviewWorkbook {
    private ReviewWorkbook() { }
    public record Sheet(String name, List<List<Object>> rows) { }

    public static byte[] create(List<List<Object>> rows) {
        return create("근태 검토", rows);
    }
    static byte[] create(String sheetName, List<List<Object>> rows) {
        return createSheets(List.of(new Sheet(sheetName, rows)));
    }

    public static byte[] createSheets(List<Sheet> sheets) {
        if (sheets.isEmpty()) throw new IllegalArgumentException("A workbook requires a worksheet");
        var names = new HashSet<String>();
        var types = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                """.stripTrailing());
        var workbook = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>
                """.stripTrailing());
        var relationships = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                """.stripTrailing());
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (int i = 0; i < sheets.size(); i++) {
                Sheet sheet = sheets.get(i);
                String name = sheet.name();
                if (name.isBlank() || name.length() > 31 || name.matches(".*[:\\\\/?*\\[\\]].*")
                        || !names.add(name.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("Invalid or duplicate worksheet name");
                }
                int id = i + 1;
                String part = "worksheets/sheet" + id + ".xml";
                types.append(("<Override PartName=\"/xl/%s\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>").formatted(part));
                workbook.append("<sheet name=\"%s\" sheetId=\"%d\" r:id=\"rId%d\"/>".formatted(xml(name), id, id));
                relationships.append(("<Relationship Id=\"rId%d\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"%s\"/>").formatted(id, part));
                entry(zip, "xl/" + part, worksheet(sheet.rows()));
            }
            entry(zip, "[Content_Types].xml", types.append("</Types>\n").toString());
            entry(zip, "_rels/.rels", """
                <?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>
                """);
            entry(zip, "xl/workbook.xml", workbook.append("</sheets></workbook>\n").toString());
            entry(zip, "xl/_rels/workbook.xml.rels", relationships.append("</Relationships>\n").toString());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return output.toByteArray();
    }

    private static String worksheet(List<List<Object>> rows) {
        if(rows==null||rows.size()>1_048_576)throw new IllegalArgumentException("Invalid worksheet row count");
        var sheet=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        int rowNumber=0;
        for(var row:rows) {
            if(row==null||row.size()>16_384)throw new IllegalArgumentException("Invalid worksheet column count");
            sheet.append("<row r=\"").append(++rowNumber).append("\">");int column=0;
            for(Object value:row) {
                String reference=column(++column)+rowNumber;
                sheet.append("<c r=\"").append(reference).append("\"");
                if(value instanceof Long||value instanceof Integer||value instanceof Short||value instanceof Byte||value instanceof BigDecimal
                        || value instanceof Double decimal && Double.isFinite(decimal)) {
                    sheet.append(" t=\"n\"><v>").append(value instanceof BigDecimal decimal ? decimal.toPlainString() : value).append("</v></c>");
                } else {
                    if(value!=null&&!(value instanceof String))throw new IllegalArgumentException("Only text and finite numeric worksheet values are supported");
                    String text=value==null?"미확정":(String)value;
                    sheet.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(text)).append("</t></is></c>");
                }
            }
            sheet.append("</row>");
        }
        return sheet.append("</sheetData></worksheet>").toString();
    }
    private static void entry(ZipOutputStream zip,String name,String content) throws IOException {
        var entry=new ZipEntry(name);entry.setTime(0);zip.putNextEntry(entry);zip.write(content.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
    private static String column(int value) {
        var result=new StringBuilder();while(value>0){value--;result.append((char)('A'+value%26));value/=26;}return result.reverse().toString();
    }
    private static String xml(String value) {
        if(value.codePointCount(0,value.length())>32_767||value.codePoints().anyMatch(c->!(c==9||c==10||c==13
                ||c>=0x20&&c<=0xd7ff||c>=0xe000&&c<=0xfffd||c>=0x10000&&c<=0x10ffff)))throw new IllegalArgumentException("Invalid XML cell text");
        return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");
    }
}
