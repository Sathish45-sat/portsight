import { useState, useRef } from 'react';
import {
  BROKER_PRESETS,
  TARGET_FIELDS,
  autoDetectColumnMapping,
  buildStructuredRowsFromMapping,
  detectDateOrder,
  detectHeaderRowIndex,
  formatCellValue,
  parseSpreadsheetFile,
  saveMappingPreset,
} from '../../utils/importParsers';

const MAX_FILE_BYTES = 5 * 1024 * 1024;

export const SmartFileImportTab = ({ isBusy, onPreviewRows, onDownloadTemplate, onClearPreview }) => {
  const fileInputRef = useRef(null);

  const [fileName, setFileName] = useState('');
  const [sheets, setSheets] = useState([]);
  const [selectedSheetIndex, setSelectedSheetIndex] = useState(0);
  const [headerRowIndex, setHeaderRowIndex] = useState(0);
  const [presetId, setPresetId] = useState('auto');
  const [mapping, setMapping] = useState({});
  const [defaultAssetType, setDefaultAssetType] = useState('STOCK');
  const [dateOrder, setDateOrder] = useState('DMY');
  const [dateOrderAutoDetected, setDateOrderAutoDetected] = useState(false);
  const [localError, setLocalError] = useState('');

  const activeSheet = sheets[selectedSheetIndex] || null;
  const rawRows = activeSheet?.rows || [];
  const headerRow = rawRows[headerRowIndex] || [];
  const sampleDataRow = rawRows[headerRowIndex + 1] || [];

  const updateDetectedDateOrder = (rows, hIdx, colMapping) => {
    const dateColIdx = colMapping?.date;
    if (typeof dateColIdx !== 'number' || dateColIdx < 0) {
      setDateOrder('DMY');
      setDateOrderAutoDetected(false);
      return;
    }
    const sampleDates = rows.slice(hIdx + 1).map((r) => formatCellValue(r[dateColIdx]));
    const detected = detectDateOrder(sampleDates);
    setDateOrder(detected.order);
    setDateOrderAutoDetected(detected.confident);
  };

  const applySheetState = (nextSheets, nextSheetIdx, nextHeaderIdx = null, nextPreset = 'auto') => {
    const sheet = nextSheets[nextSheetIdx];
    const rows = sheet?.rows || [];
    const resolvedHeaderIdx =
      nextHeaderIdx !== null ? nextHeaderIdx : detectHeaderRowIndex(rows);
    const headers = rows[resolvedHeaderIdx] || [];
    const detected = autoDetectColumnMapping(headers, nextPreset);

    setSelectedSheetIndex(nextSheetIdx);
    setHeaderRowIndex(resolvedHeaderIdx);
    setPresetId(nextPreset);
    setMapping(detected);
    updateDetectedDateOrder(rows, resolvedHeaderIdx, detected);
  };

  const handleFileSelected = async (file) => {
    onClearPreview();
    setLocalError('');

    if (!file) {
      setFileName('');
      setSheets([]);
      return;
    }

    const lower = file.name.toLowerCase();
    if (!lower.endsWith('.xlsx') && !lower.endsWith('.csv') && !lower.endsWith('.tsv')) {
      setLocalError('Unsupported file type. Please choose a .xlsx or .csv file.');
      setSheets([]);
      return;
    }
    if (file.size > MAX_FILE_BYTES) {
      setLocalError('File exceeds the 5 MB maximum size limit.');
      setSheets([]);
      return;
    }

    try {
      const parsedSheets = await parseSpreadsheetFile(file);
      setFileName(file.name);
      setSheets(parsedSheets);
      applySheetState(parsedSheets, 0, null, 'auto');
    } catch (err) {
      setLocalError(err.message || 'Could not read the uploaded spreadsheet.');
      setSheets([]);
    }
  };

  const handleSheetChange = (idx) => {
    onClearPreview();
    setLocalError('');
    applySheetState(sheets, idx, null, presetId);
  };

  const handleHeaderRowChange = (idx) => {
    onClearPreview();
    setLocalError('');
    applySheetState(sheets, selectedSheetIndex, idx, presetId);
  };

  const handlePresetChange = (nextPreset) => {
    onClearPreview();
    setLocalError('');
    setPresetId(nextPreset);
    const nextMap = autoDetectColumnMapping(headerRow, nextPreset);
    setMapping(nextMap);
    updateDetectedDateOrder(rawRows, headerRowIndex, nextMap);
  };

  const handleColumnChange = (targetKey, colIndex) => {
    onClearPreview();
    setLocalError('');
    setMapping((prev) => {
      const next = { ...prev, [targetKey]: colIndex };
      saveMappingPreset(headerRow, next);
      if (targetKey === 'date') {
        updateDetectedDateOrder(rawRows, headerRowIndex, next);
      }
      return next;
    });
  };

  const hasIdentifier =
    (typeof mapping.symbol === 'number' && mapping.symbol >= 0) ||
    (typeof mapping.name === 'number' && mapping.name >= 0);

  const missingRequiredFields = TARGET_FIELDS.filter(
    (f) => f.required && (typeof mapping[f.key] !== 'number' || mapping[f.key] < 0)
  );

  const handleRunPreview = () => {
    if (!activeSheet) return;
    if (missingRequiredFields.length > 0 || !hasIdentifier) {
      const missingLabels = missingRequiredFields.map((f) => f.label);
      if (!hasIdentifier) {
        missingLabels.push('Symbol or Asset / Scheme Name');
      }
      setLocalError(`Please map all required columns: ${missingLabels.join(', ')}`);
      return;
    }

    const normalizedRows = buildStructuredRowsFromMapping(
      rawRows,
      headerRowIndex,
      mapping,
      defaultAssetType,
      dateOrder
    );

    if (normalizedRows.length === 0) {
      setLocalError('No data rows found below the selected header row.');
      return;
    }

    saveMappingPreset(headerRow, mapping);
    setLocalError('');
    onPreviewRows({
      fileName: fileName || 'Uploaded Spreadsheet',
      dayFirst: dateOrder === 'DMY',
      rows: normalizedRows,
    });
  };

  const mappedDataPreview = activeSheet
    ? buildStructuredRowsFromMapping(
        rawRows.slice(0, headerRowIndex + 6),
        headerRowIndex,
        mapping,
        defaultAssetType,
        dateOrder
      )
    : [];

  return (
    <section className="bg-surface border border-rule rounded-sm p-6 mb-8 space-y-5">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold text-ink">
            Upload Excel (.xlsx) or CSV with smart column mapping
          </h2>
          <p className="text-xs text-muted mt-0.5">
            Drop any broker export (Zerodha, Groww, custom Excel/CSV). Map columns once in the browser — no manual file editing needed.
          </p>
        </div>

        <button
          type="button"
          id="download-csv-template-btn"
          onClick={onDownloadTemplate}
          className="bg-canvas text-ink border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:bg-slate-100 transition-colors cursor-pointer self-start sm:self-auto shrink-0"
        >
          Download template CSV
        </button>
      </div>

      <div className="flex flex-col sm:flex-row sm:items-center gap-3">
        <label htmlFor="spreadsheet-file-input" className="sr-only">
          Select Excel or CSV file
        </label>
        <input
          ref={fileInputRef}
          id="spreadsheet-file-input"
          type="file"
          accept=".xlsx,.csv,.tsv,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
          onChange={(e) => handleFileSelected(e.target.files?.[0] || null)}
          disabled={isBusy}
          className="block w-full text-sm text-ink file:mr-4 file:py-1.5 file:px-3.5 file:rounded-sm file:border file:border-rule file:text-sm file:font-medium file:bg-canvas file:text-ink hover:file:bg-slate-100 file:cursor-pointer cursor-pointer"
        />
      </div>

      {localError && (
        <div role="alert" className="p-3 border border-loss/40 bg-loss/5 text-sm text-loss rounded-sm">
          {localError}
        </div>
      )}

      {activeSheet && (
        <div className="border-t border-rule pt-5 space-y-5">
          {/* Sheet, Header Row, Preset, Date Order & Default Asset Type Controls */}
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3">
            {sheets.length > 1 && (
              <div>
                <label className="block text-xs font-medium text-muted mb-1">
                  Excel Sheet
                </label>
                <select
                  value={selectedSheetIndex}
                  onChange={(e) => handleSheetChange(Number(e.target.value))}
                  disabled={isBusy}
                  className="w-full border border-rule bg-canvas rounded-sm px-2.5 py-1.5 text-sm text-ink"
                >
                  {sheets.map((s, idx) => (
                    <option key={s.name + idx} value={idx}>
                      {s.name} ({Math.max(0, s.rows.length - 1)} rows)
                    </option>
                  ))}
                </select>
              </div>
            )}

            <div>
              <label className="block text-xs font-medium text-muted mb-1">
                Header Row
              </label>
              <select
                value={headerRowIndex}
                onChange={(e) => handleHeaderRowChange(Number(e.target.value))}
                disabled={isBusy}
                className="w-full border border-rule bg-canvas rounded-sm px-2.5 py-1.5 text-sm text-ink"
              >
                {rawRows.slice(0, 20).map((row, idx) => (
                  <option key={idx} value={idx}>
                    Row {idx + 1}: {row.filter(Boolean).slice(0, 3).join(', ') || '(empty)'}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label className="block text-xs font-medium text-muted mb-1">
                Format Preset
              </label>
              <select
                value={presetId}
                onChange={(e) => handlePresetChange(e.target.value)}
                disabled={isBusy}
                className="w-full border border-rule bg-canvas rounded-sm px-2.5 py-1.5 text-sm text-ink"
              >
                {BROKER_PRESETS.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.label}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label htmlFor="date-order-select" className="block text-xs font-medium text-muted mb-1">
                Date order {dateOrderAutoDetected ? '(auto-detected)' : ''}
              </label>
              <select
                id="date-order-select"
                value={dateOrder}
                onChange={(e) => {
                  onClearPreview();
                  setDateOrder(e.target.value);
                  setDateOrderAutoDetected(false);
                }}
                disabled={isBusy}
                className="w-full border border-rule bg-canvas rounded-sm px-2.5 py-1.5 text-sm text-ink"
              >
                <option value="DMY">Day first (DD/MM/YYYY)</option>
                <option value="MDY">Month first (MM/DD/YYYY)</option>
              </select>
            </div>

            <div>
              <label className="block text-xs font-medium text-muted mb-1">
                Default Asset Type (if unmapped)
              </label>
              <select
                value={defaultAssetType}
                onChange={(e) => {
                  onClearPreview();
                  setDefaultAssetType(e.target.value);
                }}
                disabled={isBusy}
                className="w-full border border-rule bg-canvas rounded-sm px-2.5 py-1.5 text-sm text-ink"
              >
                <option value="STOCK">Stock (STOCK)</option>
                <option value="MUTUAL_FUND">Mutual Fund (MUTUAL_FUND)</option>
              </select>
            </div>
          </div>

          {/* Column Mapper */}
          <div>
            <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-1 mb-2">
              <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">
                Map columns from &ldquo;{fileName}&rdquo;
              </h3>
              <span className="text-xs text-muted">
                For Mutual Funds without a ticker, map Scheme Name to Asset / Scheme Name and leave Symbol unmapped.
              </span>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3">
              {TARGET_FIELDS.map((field) => {
                const selectedColIdx = mapping[field.key] ?? -1;
                const isMissingRequired =
                  (field.required && selectedColIdx < 0) ||
                  (!hasIdentifier && (field.key === 'symbol' || field.key === 'name'));
                return (
                  <div
                    key={field.key}
                    className={`border rounded-sm p-2.5 bg-canvas ${
                      isMissingRequired ? 'border-loss/50' : 'border-rule'
                    }`}
                  >
                    <label
                      htmlFor={`map-col-${field.key}`}
                      className="block text-xs font-medium text-ink mb-1"
                    >
                      {field.label}{' '}
                      {field.required && <span className="text-loss">*</span>}
                    </label>
                    <select
                      id={`map-col-${field.key}`}
                      value={selectedColIdx}
                      onChange={(e) => handleColumnChange(field.key, Number(e.target.value))}
                      disabled={isBusy}
                      className="w-full border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink"
                    >
                      <option value={-1}>
                        {field.key === 'assetType'
                          ? `Use default (${defaultAssetType})`
                          : '— Not mapped —'}
                      </option>
                      {headerRow.map((colTitle, colIdx) => {
                        const titleText = formatCellValue(colTitle) || `Column ${colIdx + 1}`;
                        const sampleText = formatCellValue(sampleDataRow[colIdx]);
                        return (
                          <option key={colIdx} value={colIdx}>
                            {titleText}
                            {sampleText ? ` (e.g. "${sampleText}")` : ''}
                          </option>
                        );
                      })}
                    </select>
                  </div>
                );
              })}
            </div>
          </div>

          {/* Live sample preview before hitting server */}
          {mappedDataPreview.length > 0 && (
            <div className="space-y-1.5">
              <span className="text-xs font-medium text-muted block">
                Sample normalized rows (first {mappedDataPreview.length}, dates standardized to ISO):
              </span>
              <div className="border border-rule rounded-sm overflow-x-auto">
                <table className="w-full text-left text-xs border-collapse">
                  <thead>
                    <tr className="border-b border-rule bg-canvas text-muted">
                      <th className="py-1.5 px-2.5">Date</th>
                      <th className="py-1.5 px-2.5">Symbol</th>
                      <th className="py-1.5 px-2.5">Name</th>
                      <th className="py-1.5 px-2.5">Asset</th>
                      <th className="py-1.5 px-2.5">Side</th>
                      <th className="py-1.5 px-2.5 text-right">Qty</th>
                      <th className="py-1.5 px-2.5 text-right">Price</th>
                      <th className="py-1.5 px-2.5">Trade ID</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-rule">
                    {mappedDataPreview.map((r, idx) => (
                      <tr key={idx}>
                        <td className="py-1.5 px-2.5 whitespace-nowrap">{r.date || '—'}</td>
                        <td className="py-1.5 px-2.5 font-medium">{r.symbol || '—'}</td>
                        <td className="py-1.5 px-2.5 text-muted">{r.name || '—'}</td>
                        <td className="py-1.5 px-2.5 text-muted">{r.assetType || '—'}</td>
                        <td className="py-1.5 px-2.5">{r.type || '—'}</td>
                        <td className="py-1.5 px-2.5 text-right tabular-nums">{r.quantity || '—'}</td>
                        <td className="py-1.5 px-2.5 text-right tabular-nums">{r.price || '—'}</td>
                        <td className="py-1.5 px-2.5 text-muted">{r.externalId || '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          <div className="flex items-center justify-end pt-1">
            <button
              type="button"
              id="preview-mapped-file-btn"
              onClick={handleRunPreview}
              disabled={isBusy || missingRequiredFields.length > 0 || !hasIdentifier}
              className="bg-accent text-surface text-sm font-medium px-4 py-2 rounded-sm hover:opacity-95 transition-opacity cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            >
              {isBusy ? 'Validating...' : 'Validate & preview import'}
            </button>
          </div>
        </div>
      )}
    </section>
  );
};

export default SmartFileImportTab;
