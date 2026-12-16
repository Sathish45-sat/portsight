import Papa from 'papaparse';
import readXlsxFile from 'read-excel-file/browser';

export const TARGET_FIELDS = [
  { key: 'date', label: 'Trade Date', required: true },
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

const HEADER_MATCHERS = {
  auto: {
    date: ['date', 'tradedate', 'transactiondate', 'txdate', 'orderexecutiontime', 'executiondate', 'executiondateandtime', 'timestamp'],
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
 * Formats Excel/CSV cell values cleanly without UTC off-by-one timezone shifts.
 */
export function formatCellValue(cell) {
  if (cell === null || cell === undefined) {
    return '';
  }
  if (cell instanceof Date) {
    if (Number.isNaN(cell.getTime())) {
      return '';
    }
    const y = cell.getFullYear();
    const m = pad2(cell.getMonth() + 1);
    const d = pad2(cell.getDate());
    const hh = cell.getHours();
    const mm = cell.getMinutes();
    const ss = cell.getSeconds();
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

    // 1. Exact candidate match in priority order
    for (const alias of candidates) {
      const idx = normalizedHeaders.findIndex((h, i) => !usedIndices.has(i) && h === alias);
      if (idx !== -1) {
        matchedIdx = idx;
        break;
      }
    }

    // 2. Substring fallback only for auto preset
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
 * Builds normalized transaction payloads for POST /imports/rows from mapped sheet rows.
 */
export function buildStructuredRowsFromMapping(sheetRows, headerRowIndex, mapping, defaultAssetType = 'STOCK') {
  const dataRows = [];
  for (let i = headerRowIndex + 1; i < sheetRows.length; i++) {
    const rawRow = sheetRows[i];
    if (!isRowNonEmpty(rawRow)) continue;

    const readCol = (key) => {
      const idx = mapping[key];
      if (typeof idx !== 'number' || idx < 0) return '';
      return formatCellValue(rawRow[idx]);
    };

    const rawAssetType = readCol('assetType');
    dataRows.push({
      rowNumber: i + 1,
      date: readCol('date'),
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
