import Papa from 'papaparse';
import readXlsxFile from 'read-excel-file/browser';

export const TARGET_FIELDS = [
  { key: 'date', label: 'Trade Date', required: true },
  { key: 'time', label: 'Trade Time (optional)', required: false },
  { key: 'symbol', label: 'Symbol / ISIN (or map Name)', required: false },
  { key: 'name', label: 'Asset / Scheme Name', required: false },
  { key: 'type', label: 'Buy / Sell Type', required: true },
  { key: 'quantity', label: 'Quantity / Units', required: true },
  { key: 'price', label: 'Price / NAV', required: true },
  { key: 'assetType', label: 'Asset Type (Stock / MF)', required: false },
  { key: 'externalId', label: 'Trade / Order ID', required: false },
];

export const BROKER_PRESETS = [
  { id: 'auto', label: 'Auto-detect headers' },
  { id: 'portsight', label: 'PortSight Template' },
  { id: 'zerodha', label: 'Zerodha Console Tradebook' },
  { id: 'groww', label: 'Groww Order History' },
];

const MONTH_ABBR_MAP = {
  jan: '01', feb: '02', mar: '03', apr: '04', may: '05', jun: '06',
  jul: '07', aug: '08', sep: '09', oct: '10', nov: '11', dec: '12',
};

const HEADER_MATCHERS = {
  auto: {
    date: ['date', 'tradedate', 'transactiondate', 'txdate', 'orderexecutiontime', 'executiondate', 'executiondateandtime', 'timestamp'],
    time: ['time', 'tradetime', 'transactiontime', 'executiontime'],
    symbol: ['symbol', 'tradingsymbol', 'ticker', 'scrip', 'script', 'stocksymbol', 'isin'],
    name: ['name', 'assetname', 'companyname', 'company', 'securityname', 'stockname', 'instrumentname', 'schemename', 'scheme', 'fundname'],
    assetType: ['assettype', 'instrumenttype', 'segment', 'category', 'assetclass'],
    type: ['type', 'transactiontype', 'tradetype', 'txtype', 'side', 'buysell', 'action', 'purchaseredeem'],
    quantity: ['quantity', 'qty', 'units', 'shares', 'filledqty'],
    price: ['price', 'priceperunit', 'avgprice', 'averageprice', 'rate', 'nav', 'tradeprice', 'executionprice'],
    externalId: ['externalid', 'tradeid', 'orderid', 'referenceid', 'refid', 'exchangeorderid'],
  },
  portsight: {
    date: ['date', 'tradedate'],
    time: ['time', 'tradetime'],
    symbol: ['symbol'],
    name: ['name', 'assetname'],
    assetType: ['assettype'],
    type: ['type', 'transactiontype'],
    quantity: ['quantity'],
    price: ['price', 'priceperunit'],
    externalId: ['externalid', 'tradeid'],
  },
  zerodha: {
    date: ['orderexecutiontime', 'tradedate', 'date'],
    time: ['time', 'tradetime', 'executiontime'],
    symbol: ['symbol', 'tradingsymbol'],
    name: ['name', 'instrumentname'],
    assetType: ['segment', 'assettype'],
    type: ['tradetype', 'type', 'transactiontype'],
    quantity: ['quantity', 'qty'],
    price: ['price', 'averageprice'],
    externalId: ['tradeid', 'orderid'],
  },
  groww: {
    date: ['executiondateandtime', 'executiondate', 'tradedate', 'date'],
    time: ['time', 'executiontime'],
    symbol: ['symbol', 'isin', 'tradingsymbol'],
    name: ['schemename', 'scheme', 'stockname', 'name'],
    assetType: ['assettype', 'category'],
    type: ['type', 'transactiontype', 'side', 'purchaseredeem'],
    quantity: ['quantity', 'units', 'qty'],
    price: ['nav', 'price', 'value', 'priceperunit'],
    externalId: ['orderid', 'tradeid', 'externalid'],
  },
};

export function normalizeHeaderToken(value) {
  return String(value ?? '')
    .replace(/^\uFEFF/, '')
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]/g, '');
}

function pad2(num) {
  return String(num).padStart(2, '0');
}

/**
 * Formats Excel/CSV cell values using UTC components for Date objects.
 * read-excel-file constructs Excel serial dates & ISO timestamps in UTC+0,
 * so reading local getters shifts dates backward in UTC- timezones or injects 05:30 in IST.
 */
export function formatCellValue(cell) {
  if (cell === null || cell === undefined) {
    return '';
  }
  if (cell instanceof Date) {
    if (Number.isNaN(cell.getTime())) {
      return '';
    }
    const y = cell.getUTCFullYear();
    const m = pad2(cell.getUTCMonth() + 1);
    const d = pad2(cell.getUTCDate());
    const hh = cell.getUTCHours();
    const mm = cell.getUTCMinutes();
    const ss = cell.getUTCSeconds();
    if (hh === 0 && mm === 0 && ss === 0) {
      return `${y}-${m}-${d}`;
    }
    return `${y}-${m}-${d}T${pad2(hh)}:${pad2(mm)}:${pad2(ss)}`;
  }
  return String(cell).trim();
}

function isRowNonEmpty(row) {
  return Array.isArray(row) && row.some((cell) => formatCellValue(cell) !== '');
}

/**
 * Auto-detects DMY vs MDY date order across mapped date values when any numeric part > 12.
 * Returns { order: 'DMY' | 'MDY', confident: boolean }.
 */
export function detectDateOrder(dateValues) {
  let hasFirstGt12 = false;
  let hasSecondGt12 = false;

  for (const val of dateValues || []) {
    const raw = String(val ?? '').trim();
    const match = raw.match(/^(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?:\s|$)/);
    if (!match) continue;
    const first = Number(match[1]);
    const second = Number(match[2]);
    if (first > 12 && second <= 12) hasFirstGt12 = true;
    if (second > 12 && first <= 12) hasSecondGt12 = true;
  }

  if (hasSecondGt12 && !hasFirstGt12) {
    return { order: 'MDY', confident: true };
  }
  if (hasFirstGt12 && !hasSecondGt12) {
    return { order: 'DMY', confident: true };
  }
  return { order: 'DMY', confident: false };
}

function parseTimeString(rawTime) {
  if (!rawTime || !String(rawTime).trim()) return '';
  const cleaned = String(rawTime).trim();
  const match = cleaned.match(/^(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?(?:\s*(AM|PM))?$/i);
  if (!match) return null;

  let hh = Number(match[1]);
  const mm = Number(match[2]);
  const ss = Number(match[3] ?? '0');
  const ampm = match[4]?.toUpperCase();

  if (ampm) {
    if (hh === 12) hh = ampm === 'AM' ? 0 : 12;
    else if (ampm === 'PM') hh += 12;
  }
  if (hh > 23 || mm > 59 || ss > 59) return null;
  return `${pad2(hh)}:${pad2(mm)}:${pad2(ss)}`;
}

/**
 * Normalizes a spreadsheet date (+ optional time column) into unambiguous ISO yyyy-MM-dd
 * (or yyyy-MM-ddTHH:mm:ss when a non-midnight time is present) before calling /imports/rows.
 */
export function normalizeMappedDateString(rawDate, rawTime = '', dateOrder = 'DMY') {
  const dateStr = String(rawDate ?? '').trim();
  if (!dateStr) return '';

  const parsedTimeCol = parseTimeString(rawTime);
  const attachTime = (isoDate, inlineTime = '') => {
    const timePart = parsedTimeCol || inlineTime;
    if (timePart && timePart !== '00:00:00') {
      return `${isoDate}T${timePart}`;
    }
    return isoDate;
  };

  // Already ISO yyyy-MM-dd (with optional time)
  const isoMatch = dateStr.match(/^(\d{4})[/-](\d{1,2})[/-](\d{1,2})(?:[T\s](.+))?$/);
  if (isoMatch) {
    const isoDate = `${isoMatch[1]}-${pad2(isoMatch[2])}-${pad2(isoMatch[3])}`;
    const inlineTime = isoMatch[4] ? parseTimeString(isoMatch[4]) : '';
    if (isoMatch[4] && inlineTime === null) return dateStr;
    return attachTime(isoDate, inlineTime || '');
  }

  // DD-MMM-YYYY or D-MMM-YYYY
  const mmmMatch = dateStr.match(/^(\d{1,2})[-/\s]([A-Za-z]{3})[-/\s](\d{4})(?:[T\s](.+))?$/);
  if (mmmMatch) {
    const month = MONTH_ABBR_MAP[mmmMatch[2].toLowerCase()];
    if (month) {
      const isoDate = `${mmmMatch[3]}-${month}-${pad2(mmmMatch[1])}`;
      const inlineTime = mmmMatch[4] ? parseTimeString(mmmMatch[4]) : '';
      if (mmmMatch[4] && inlineTime === null) return dateStr;
      return attachTime(isoDate, inlineTime || '');
    }
  }

  // Numeric DD/MM/YYYY or MM/DD/YYYY
  const numericMatch = dateStr.match(/^(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?:[T\s](.+))?$/);
  if (numericMatch) {
    const p1 = Number(numericMatch[1]);
    const p2 = Number(numericMatch[2]);
    const yyyy = numericMatch[3];
    const day = dateOrder === 'MDY' ? p2 : p1;
    const month = dateOrder === 'MDY' ? p1 : p2;

    if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
      const check = new Date(Date.UTC(Number(yyyy), month - 1, day));
      if (
        check.getUTCFullYear() === Number(yyyy) &&
        check.getUTCMonth() === month - 1 &&
        check.getUTCDate() === day
      ) {
        const isoDate = `${yyyy}-${pad2(month)}-${pad2(day)}`;
        const inlineTime = numericMatch[4] ? parseTimeString(numericMatch[4]) : '';
        if (numericMatch[4] && inlineTime === null) return dateStr;
        return attachTime(isoDate, inlineTime || '');
      }
    }
  }

  return dateStr;
}

/**
 * Finds the best header row index (skipping leading broker report banners/metadata rows).
 */
export function detectHeaderRowIndex(rows) {
  if (!Array.isArray(rows) || rows.length === 0) {
    return 0;
  }
  const allKnownTokens = new Set(Object.values(HEADER_MATCHERS.auto).flat());
  let bestIdx = 0;
  let bestScore = -1;

  const searchLimit = Math.min(rows.length, 25);
  for (let i = 0; i < searchLimit; i++) {
    const row = rows[i];
    if (!isRowNonEmpty(row)) continue;
    const nonEmptyCount = row.filter((c) => formatCellValue(c) !== '').length;
    if (nonEmptyCount < 3) continue;

    let matchCount = 0;
    for (const cell of row) {
      const token = normalizeHeaderToken(cell);
      if (allKnownTokens.has(token)) {
        matchCount++;
      }
    }
    const score = matchCount * 10 + nonEmptyCount;
    if (matchCount >= 2 && score > bestScore) {
      bestScore = score;
      bestIdx = i;
    }
  }

  if (bestScore >= 0) {
    return bestIdx;
  }

  const firstNonEmpty = rows.findIndex((r) => isRowNonEmpty(r));
  return firstNonEmpty >= 0 ? firstNonEmpty : 0;
}

/**
 * Parses an .xlsx or .csv File object in the browser and returns sheet data.
 */
export async function parseSpreadsheetFile(file) {
  const lowerName = (file?.name || '').toLowerCase();
  if (lowerName.endsWith('.xlsx')) {
    const sheets = await readXlsxFile(file);
    if (!sheets || sheets.length === 0) {
      throw new Error('The uploaded Excel workbook contains no sheets.');
    }
    const normalizedSheets = sheets
      .map((sheet) => ({
        name: sheet.name || 'Sheet1',
        rows: (sheet.data || []).map((row) => (row || []).map(formatCellValue)),
      }))
      .filter((s) => s.rows.some(isRowNonEmpty));

    if (normalizedSheets.length === 0) {
      throw new Error('The uploaded Excel workbook is empty.');
    }
    return normalizedSheets;
  }

  if (lowerName.endsWith('.csv') || lowerName.endsWith('.tsv') || lowerName.endsWith('.txt')) {
    const text = await file.text();
    const parsed = Papa.parse(text, {
      skipEmptyLines: true,
    });
    if (parsed.errors?.length && (!parsed.data || parsed.data.length === 0)) {
      throw new Error(parsed.errors[0].message || 'Unable to parse CSV file.');
    }
    const rows = (parsed.data || [])
      .map((row) => (Array.isArray(row) ? row.map(formatCellValue) : []))
      .filter(isRowNonEmpty);

    if (rows.length === 0) {
      throw new Error('The uploaded CSV file contains no rows.');
    }
    return [{ name: 'CSV', rows }];
  }

  throw new Error('Unsupported file format. Please upload a .xlsx or .csv file.');
}

function getMappingStorageKey(headers) {
  const sig = headers.map(normalizeHeaderToken).join('|');
  return `portsight_col_map_${sig}`;
}

export function loadSavedMapping(headers) {
  try {
    if (!headers || headers.length === 0) return null;
    const raw = localStorage.getItem(getMappingStorageKey(headers));
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function saveMappingPreset(headers, mapping) {
  try {
    if (!headers || headers.length === 0) return;
    localStorage.setItem(getMappingStorageKey(headers), JSON.stringify(mapping));
  } catch {
    // Ignore storage quota errors
  }
}

/**
 * Automatically maps source column indices to PortSight transaction fields.
 */
export function autoDetectColumnMapping(headers, presetId = 'auto') {
  if (presetId === 'auto') {
    const saved = loadSavedMapping(headers);
    if (saved && typeof saved === 'object') {
      const validSaved = {};
      for (const field of TARGET_FIELDS) {
        const idx = saved[field.key];
        validSaved[field.key] =
          typeof idx === 'number' && idx >= 0 && idx < headers.length ? idx : -1;
      }
      return validSaved;
    }
  }

  const normalizedHeaders = headers.map((h) => normalizeHeaderToken(h));
  const matchTable = HEADER_MATCHERS[presetId] || HEADER_MATCHERS.auto;
  const mapping = {};
  const usedIndices = new Set();

  for (const field of TARGET_FIELDS) {
    const candidates = matchTable[field.key] || [];
    let matchedIdx = -1;

    for (const alias of candidates) {
      const idx = normalizedHeaders.findIndex((h, i) => !usedIndices.has(i) && h === alias);
      if (idx !== -1) {
        matchedIdx = idx;
        break;
      }
    }

    if (matchedIdx === -1 && presetId === 'auto') {
      for (const alias of candidates) {
        if (alias.length < 4) continue;
        const idx = normalizedHeaders.findIndex(
          (h, i) => !usedIndices.has(i) && h.includes(alias)
        );
        if (idx !== -1) {
          matchedIdx = idx;
          break;
        }
      }
    }

    mapping[field.key] = matchedIdx;
    if (matchedIdx !== -1) {
      usedIndices.add(matchedIdx);
    }
  }

  return mapping;
}

/**
 * Builds normalized transaction payloads for POST /imports/rows from mapped sheet rows,
 * normalizing dates to ISO yyyy-MM-dd (or yyyy-MM-ddTHH:mm:ss) before upload.
 */
export function buildStructuredRowsFromMapping(
  sheetRows,
  headerRowIndex,
  mapping,
  defaultAssetType = 'STOCK',
  dateOrder = 'DMY'
) {
  const dataRows = [];
  for (let i = headerRowIndex + 1; i < sheetRows.length; i++) {
    const rawRow = sheetRows[i];
    if (!isRowNonEmpty(rawRow)) continue;

    const readCol = (key) => {
      const idx = mapping[key];
      if (typeof idx !== 'number' || idx < 0) return '';
      return formatCellValue(rawRow[idx]);
    };

    const rawDate = readCol('date');
    const rawTime = readCol('time');
    const normalizedDate = normalizeMappedDateString(rawDate, rawTime, dateOrder);
    const rawAssetType = readCol('assetType');

    dataRows.push({
      rowNumber: i + 1,
      date: normalizedDate,
      time: rawTime,
      symbol: readCol('symbol'),
      name: readCol('name'),
      assetType: rawAssetType || defaultAssetType,
      type: readCol('type'),
      quantity: readCol('quantity'),
      price: readCol('price'),
      externalId: readCol('externalId'),
    });
  }
  return dataRows;
}

/**
 * Parses clipboard TSV/CSV text pasted from Excel or Google Sheets.
 * Automatically drops a leading header row when detected.
 */
export function parseClipboardTable(text) {
  if (!text || !text.trim()) {
    return [];
  }
  const parsed = Papa.parse(text.trim(), {
    skipEmptyLines: true,
  });
  const rows = (parsed.data || [])
    .map((row) => (Array.isArray(row) ? row.map(formatCellValue) : []))
    .filter(isRowNonEmpty);

  if (rows.length > 1) {
    const firstRowTokens = rows[0].map(normalizeHeaderToken);
    const headerHits = firstRowTokens.filter((t) =>
      ['date', 'tradedate', 'symbol', 'type', 'transactiontype', 'quantity', 'qty', 'price', 'avgbuyprice'].includes(t)
    );
    if (headerHits.length >= 2) {
      return rows.slice(1);
    }
  }
  return rows;
}
