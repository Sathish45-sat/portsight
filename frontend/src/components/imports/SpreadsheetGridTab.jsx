import { useState } from 'react';
import { parseClipboardTable } from '../../utils/importParsers';

const createEmptyRow = (defaultAssetType = 'STOCK') => ({
  date: '',
  symbol: '',
  name: '',
  assetType: defaultAssetType,
  type: 'BUY',
  quantity: '',
  price: '',
  externalId: '',
});

const SAMPLE_GRID_ROWS = [
  {
    date: '2026-10-01',
    symbol: 'INFY',
    name: 'Infosys Ltd',
    assetType: 'STOCK',
    type: 'BUY',
    quantity: '10',
    price: '1500',
    externalId: '',
  },
  {
    date: '2026-10-05',
    symbol: 'INFY',
    name: 'Infosys Ltd',
    assetType: 'STOCK',
    type: 'SELL',
    quantity: '4',
    price: '1650',
    externalId: '',
  },
  {
    date: '2026-10-10',
    symbol: 'PPFAS_FLEXI',
    name: 'Parag Parikh Flexi Cap',
    assetType: 'MUTUAL_FUND',
    type: 'BUY',
    quantity: '25.5',
    price: '82.45',
    externalId: '',
  },
];

function isRowTouched(row) {
  return Boolean(
    row.date.trim() ||
      row.symbol.trim() ||
      row.name.trim() ||
      row.quantity.trim() ||
      row.price.trim() ||
      row.externalId.trim()
  );
}

function mapPastedColumnsToGridRow(cols, defaultAssetType) {
  const get = (i) => (cols[i] ?? '').trim();
  const isSide = (val) => ['BUY', 'SELL', 'B', 'S'].includes(val.toUpperCase());

  if (cols.length >= 8) {
    return {
      date: get(0),
      symbol: get(1),
      name: get(2),
      assetType: get(3) || defaultAssetType,
      type: get(4) || 'BUY',
      quantity: get(5),
      price: get(6),
      externalId: get(7),
    };
  }
  if (cols.length === 7) {
    if (isSide(get(3))) {
      return {
        date: get(0),
        symbol: get(1),
        name: get(2),
        assetType: defaultAssetType,
        type: get(3),
        quantity: get(4),
        price: get(5),
        externalId: get(6),
      };
    }
    return {
      date: get(0),
      symbol: get(1),
      name: '',
      assetType: get(2) || defaultAssetType,
      type: get(3) || 'BUY',
      quantity: get(4),
      price: get(5),
      externalId: get(6),
    };
  }
  if (cols.length === 6) {
    return {
      date: get(0),
      symbol: get(1),
      name: '',
      assetType: get(2) || defaultAssetType,
      type: get(3) || 'BUY',
      quantity: get(4),
      price: get(5),
      externalId: '',
    };
  }
  if (cols.length === 5) {
    return {
      date: get(0),
      symbol: get(1),
      name: '',
      assetType: defaultAssetType,
      type: get(2) || 'BUY',
      quantity: get(3),
      price: get(4),
      externalId: '',
    };
  }
  return {
    date: get(0),
    symbol: get(1),
    name: '',
    assetType: defaultAssetType,
    type: get(2) || 'BUY',
    quantity: get(3),
    price: get(4),
    externalId: '',
  };
}

export const SpreadsheetGridTab = ({
  isBusy,
  previewErrors = [],
  onPreviewRows,
  onClearPreview,
}) => {
  const [rows, setRows] = useState([createEmptyRow(), createEmptyRow(), createEmptyRow()]);
  const [pasteBoxOpen, setPasteBoxOpen] = useState(false);
  const [pasteText, setPasteText] = useState('');
  const [defaultAssetType, setDefaultAssetType] = useState('STOCK');
  const [dateOrder, setDateOrder] = useState('DMY');
  const [localError, setLocalError] = useState('');

  const errorByRowNumber = new Map();
  for (const err of previewErrors) {
    errorByRowNumber.set(err.lineNumber, err.message);
  }

  const updateCell = (index, field, value) => {
    onClearPreview();
    setLocalError('');
    setRows((prev) => prev.map((r, i) => (i === index ? { ...r, [field]: value } : r)));
  };

  const handleAddRow = () => {
    onClearPreview();
    setRows((prev) => [...prev, createEmptyRow(defaultAssetType)]);
  };

  const handleDuplicateRow = (index) => {
    onClearPreview();
    setRows((prev) => {
      const next = [...prev];
      next.splice(index + 1, 0, { ...prev[index] });
      return next;
    });
  };

  const handleRemoveRow = (index) => {
    onClearPreview();
    setRows((prev) => {
      if (prev.length === 1) return [createEmptyRow(defaultAssetType)];
      return prev.filter((_, i) => i !== index);
    });
  };

  const handleApplyPastedTable = (rawText) => {
    const parsed = parseClipboardTable(rawText);
    if (parsed.length === 0) {
      setLocalError('No valid tabular rows found in pasted text.');
      return;
    }
    const newRows = parsed.map((cols) => mapPastedColumnsToGridRow(cols, defaultAssetType));
    onClearPreview();
    setLocalError('');
    setRows((prev) => {
      const nonEmptyExisting = prev.filter(isRowTouched);
      return [...nonEmptyExisting, ...newRows];
    });
    setPasteText('');
    setPasteBoxOpen(false);
  };

  const handleGridPaste = (e) => {
    const text = e.clipboardData?.getData('text/plain') || '';
    // Only intercept multi-cell / multi-row tabular pastes; normal single-cell edits stay native
    if (!text.includes('\t') && !text.includes('\n')) {
      return;
    }
    e.preventDefault();
    handleApplyPastedTable(text);
  };

  const handleValidate = () => {
    const populated = [];
    rows.forEach((row, idx) => {
      if (isRowTouched(row)) {
        populated.push({
          rowNumber: idx + 1,
          date: row.date.trim(),
          symbol: row.symbol.trim(),
          name: row.name.trim(),
          assetType: row.assetType,
          type: row.type,
          quantity: row.quantity.trim(),
          price: row.price.trim(),
          externalId: row.externalId.trim(),
        });
      }
    });

    if (populated.length === 0) {
      setLocalError('Enter or paste at least one transaction row before previewing.');
      return;
    }

    setLocalError('');
    onPreviewRows({
      fileName: 'Spreadsheet Grid Import',
      dayFirst: dateOrder === 'DMY',
      rows: populated,
    });
  };

  return (
    <section className="bg-surface border border-rule rounded-sm p-6 mb-8 space-y-4">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold text-ink">
            Copy-paste spreadsheet grid
          </h2>
          <p className="text-xs text-muted mt-0.5">
            Copy rows from Excel or Google Sheets and press <kbd className="px-1 py-0.5 border border-rule bg-canvas rounded-xs">Ctrl+V</kbd> directly into the table, or edit cells inline.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <select
            aria-label="Date order"
            value={dateOrder}
            onChange={(e) => {
              onClearPreview();
              setDateOrder(e.target.value);
            }}
            disabled={isBusy}
            className="bg-canvas text-ink border border-rule text-xs px-2.5 py-1.5 rounded-sm"
          >
            <option value="DMY">Date order: Day first</option>
            <option value="MDY">Date order: Month first</option>
          </select>
          <button
            type="button"
            onClick={() => setPasteBoxOpen((v) => !v)}
            disabled={isBusy}
            className="bg-canvas text-ink border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:bg-slate-100 transition-colors cursor-pointer"
          >
            {pasteBoxOpen ? 'Hide paste box' : 'Paste from Excel / Sheets'}
          </button>
          <button
            type="button"
            onClick={() => {
              onClearPreview();
              setLocalError('');
              setRows(SAMPLE_GRID_ROWS.map((r) => ({ ...r })));
            }}
            disabled={isBusy}
            className="bg-canvas text-ink border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:bg-slate-100 transition-colors cursor-pointer"
          >
            Load sample
          </button>
          <button
            type="button"
            onClick={() => {
              onClearPreview();
              setLocalError('');
              setRows([createEmptyRow(defaultAssetType)]);
            }}
            disabled={isBusy}
            className="bg-canvas text-muted border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:text-ink transition-colors cursor-pointer"
          >
            Clear
          </button>
        </div>
      </div>

      {pasteBoxOpen && (
        <div className="border border-rule bg-canvas rounded-sm p-4 space-y-3">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
            <label htmlFor="grid-paste-textarea" className="text-xs font-medium text-ink">
              Paste copied spreadsheet rows (supports 5–8 columns: Date, Symbol, [Name], [AssetType], Type, Qty, Price, [Trade ID]):
            </label>
            <div className="flex items-center gap-2">
              <span className="text-xs text-muted">Default type:</span>
              <select
                value={defaultAssetType}
                onChange={(e) => setDefaultAssetType(e.target.value)}
                className="border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink"
              >
                <option value="STOCK">STOCK</option>
                <option value="MUTUAL_FUND">MUTUAL_FUND</option>
              </select>
            </div>
          </div>
          <textarea
            id="grid-paste-textarea"
            rows={4}
            value={pasteText}
            onChange={(e) => setPasteText(e.target.value)}
            placeholder={'2026-10-01\tINFY\tSTOCK\tBUY\t10\t1500\n2026-10-05\tINFY\tSTOCK\tSELL\t4\t1650'}
            className="w-full border border-rule bg-surface rounded-sm p-2.5 text-xs font-mono text-ink focus:outline-none focus:border-accent"
          />
          <div className="flex justify-end">
            <button
              type="button"
              onClick={() => handleApplyPastedTable(pasteText)}
              className="bg-accent text-surface text-xs font-medium px-3.5 py-1.5 rounded-sm hover:opacity-95 cursor-pointer"
            >
              Add pasted rows to grid
            </button>
          </div>
        </div>
      )}

      {localError && (
        <div role="alert" className="p-3 border border-loss/40 bg-loss/5 text-sm text-loss rounded-sm">
          {localError}
        </div>
      )}

      <div onPaste={handleGridPaste} className="border border-rule rounded-sm overflow-x-auto">
        <table className="w-full text-left text-xs border-collapse min-w-[820px]">
          <thead>
            <tr className="border-b border-rule bg-canvas text-muted uppercase">
              <th className="py-2 px-2 w-10 text-center">#</th>
              <th className="py-2 px-2">Date *</th>
              <th className="py-2 px-2">Symbol *</th>
              <th className="py-2 px-2">Name</th>
              <th className="py-2 px-2">Asset Type</th>
              <th className="py-2 px-2">Side *</th>
              <th className="py-2 px-2">Quantity *</th>
              <th className="py-2 px-2">Price *</th>
              <th className="py-2 px-2">Trade ID</th>
              <th className="py-2 px-2 w-20 text-right">Actions</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-rule">
            {rows.map((row, idx) => {
              const rowErr = errorByRowNumber.get(idx + 1);
              return (
                <tr key={idx} className={rowErr ? 'bg-loss/5' : ''}>
                  <td className="py-1.5 px-2 text-center tabular-nums text-muted" title={rowErr || ''}>
                    {idx + 1}
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.date}
                      onChange={(e) => updateCell(idx, 'date', e.target.value)}
                      placeholder="YYYY-MM-DD"
                      disabled={isBusy}
                      className="w-28 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.symbol}
                      onChange={(e) => updateCell(idx, 'symbol', e.target.value)}
                      placeholder="INFY"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs uppercase text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.name}
                      onChange={(e) => updateCell(idx, 'name', e.target.value)}
                      placeholder="Optional"
                      disabled={isBusy}
                      className="w-28 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <select
                      value={row.assetType}
                      onChange={(e) => updateCell(idx, 'assetType', e.target.value)}
                      disabled={isBusy}
                      className="border border-rule bg-surface rounded-sm px-1.5 py-1 text-xs text-ink"
                    >
                      <option value="STOCK">STOCK</option>
                      <option value="MUTUAL_FUND">MUTUAL_FUND</option>
                    </select>
                  </td>
                  <td className="py-1.5 px-1.5">
                    <select
                      value={row.type}
                      onChange={(e) => updateCell(idx, 'type', e.target.value)}
                      disabled={isBusy}
                      className="border border-rule bg-surface rounded-sm px-1.5 py-1 text-xs text-ink"
                    >
                      <option value="BUY">BUY</option>
                      <option value="SELL">SELL</option>
                    </select>
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.quantity}
                      onChange={(e) => updateCell(idx, 'quantity', e.target.value)}
                      placeholder="10"
                      disabled={isBusy}
                      className="w-20 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-right tabular-nums text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.price}
                      onChange={(e) => updateCell(idx, 'price', e.target.value)}
                      placeholder="1500.00"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-right tabular-nums text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={row.externalId}
                      onChange={(e) => updateCell(idx, 'externalId', e.target.value)}
                      placeholder="Optional"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-2 text-right whitespace-nowrap space-x-2">
                    <button
                      type="button"
                      onClick={() => handleDuplicateRow(idx)}
                      disabled={isBusy}
                      title="Duplicate row"
                      className="text-muted hover:text-ink cursor-pointer"
                    >
                      +1
                    </button>
                    <button
                      type="button"
                      onClick={() => handleRemoveRow(idx)}
                      disabled={isBusy}
                      title="Delete row"
                      className="text-loss hover:underline cursor-pointer"
                    >
                      ✕
                    </button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pt-1">
        <button
          type="button"
          onClick={handleAddRow}
          disabled={isBusy}
          className="bg-canvas text-ink border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:bg-slate-100 transition-colors cursor-pointer self-start"
        >
          + Add row
        </button>

        <button
          type="button"
          id="preview-grid-btn"
          onClick={handleValidate}
          disabled={isBusy}
          className="bg-accent text-surface text-sm font-medium px-4 py-2 rounded-sm hover:opacity-95 transition-opacity cursor-pointer disabled:opacity-40"
        >
          {isBusy ? 'Validating...' : 'Validate & preview grid'}
        </button>
      </div>
    </section>
  );
};

export default SpreadsheetGridTab;
