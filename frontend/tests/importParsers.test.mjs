import test from 'node:test';
import assert from 'node:assert/strict';
import { zipSync, strToU8 } from 'fflate';
import readXlsxFile from 'read-excel-file/node';
import {
  formatCellValue,
  detectDateOrder,
  normalizeMappedDateString,
} from '../src/utils/importParsers.js';
import { formatDate } from '../src/utils/formatters.js';

/**
 * Builds a minimal valid .xlsx workbook containing a numeric Excel serial date cell
 * (46082 = 2026-03-01, the 1st of March 2026) and a timestamp cell (46082.6041666667 = 2026-03-01 14:30:00).
 */
function buildTestXlsxBuffer() {
  const files = {
    '[Content_Types].xml': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
        '<Default Extension="xml" ContentType="application/xml"/>' +
        '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>' +
        '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>' +
        '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>' +
        '</Types>'
    ),
    '_rels/.rels': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>' +
        '</Relationships>'
    ),
    'xl/workbook.xml': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">' +
        '<sheets><sheet name="Trades" sheetId="1" r:id="rId1"/></sheets>' +
        '</workbook>'
    ),
    'xl/_rels/workbook.xml.rels': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>' +
        '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>' +
        '</Relationships>'
    ),
    'xl/styles.xml': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">' +
        '<numFmts count="0"/>' +
        '<fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>' +
        '<fills count="1"><fill><patternFill patternType="none"/></fill></fills>' +
        '<borders count="1"><border/></borders>' +
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>' +
        '<cellXfs count="2">' +
        '<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>' +
        '<xf numFmtId="14" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>' +
        '</cellXfs>' +
        '</styleSheet>'
    ),
    'xl/worksheets/sheet1.xml': strToU8(
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
        '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">' +
        '<sheetData>' +
        '<row r="1"><c r="A1" t="inlineStr"><is><t>date</t></is></c><c r="B1" t="inlineStr"><is><t>symbol</t></is></c></row>' +
        '<row r="2"><c r="A2" s="1"><v>46082</v></c><c r="B2" t="inlineStr"><is><t>INFY</t></is></c></row>' +
        '<row r="3"><c r="A3" s="1"><v>46082.604166666664</v></c><c r="B3" t="inlineStr"><is><t>TCS</t></is></c></row>' +
        '</sheetData>' +
        '</worksheet>'
    ),
  };
  return Buffer.from(zipSync(files));
}

test('Excel serial dates on the 1st of month stay 2026-03-01 without timezone shift', async () => {
  const xlsxBuffer = buildTestXlsxBuffer();
  const sheets = await readXlsxFile(xlsxBuffer);
  assert.equal(sheets.length, 1);

  const dateCell = sheets[0].data[1][0];
  const dateTimeCell = sheets[0].data[2][0];
  assert.ok(dateCell instanceof Date);

  assert.equal(formatCellValue(dateCell), '2026-03-01');
  assert.equal(formatCellValue(dateTimeCell), '2026-03-01T14:30:00');
  assert.equal(formatDate(formatCellValue(dateCell)), '01 Mar 2026');
});

test('detectDateOrder and normalizeMappedDateString standardize DMY and MDY to ISO yyyy-MM-dd', () => {
  const usDetection = detectDateOrder(['03/05/2026', '03/18/2026']);
  assert.equal(usDetection.order, 'MDY');
  assert.equal(usDetection.confident, true);

  const inDetection = detectDateOrder(['05/03/2026', '25/03/2026']);
  assert.equal(inDetection.order, 'DMY');
  assert.equal(inDetection.confident, true);

  assert.equal(normalizeMappedDateString('05/03/2026', '', 'DMY'), '2026-03-05');
  assert.equal(normalizeMappedDateString('03/05/2026', '', 'MDY'), '2026-03-05');
  assert.equal(normalizeMappedDateString('05/03/2026', '14:30:00', 'DMY'), '2026-03-05T14:30:00');
  assert.equal(formatDate('2026-03-05'), '05 Mar 2026');
});
