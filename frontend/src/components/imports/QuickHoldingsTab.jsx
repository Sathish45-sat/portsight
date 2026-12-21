import { useState } from 'react';
import { parseClipboardTable } from '../../utils/importParsers';

const createEmptyHolding = () => ({
  symbol: '',
  name: '',
  assetType: 'STOCK',
  quantity: '',
  avgBuyPrice: '',
  currentPrice: '',
  asOfDate: '',
});

const SAMPLE_HOLDINGS = [
  {
    symbol: 'HDFCBANK',
    name: 'HDFC Bank Ltd',
    assetType: 'STOCK',
    quantity: '15',
    avgBuyPrice: '1520.00',
    currentPrice: '1690.00',
    asOfDate: '',
  },
  {
    symbol: 'PPFAS_FLEXI',
    name: 'Parag Parikh Flexi Cap',
    assetType: 'MUTUAL_FUND',
    quantity: '120.5',
    avgBuyPrice: '72.40',
    currentPrice: '84.15',
    asOfDate: '',
  },
];

function isHoldingTouched(item) {
  return Boolean(
    item.symbol.trim() ||
      item.name.trim() ||
      item.quantity.trim() ||
      item.avgBuyPrice.trim() ||
      item.currentPrice.trim() ||
      item.asOfDate.trim()
  );
}

function mapPastedHoldingRow(cols) {
  const get = (i) => (cols[i] ?? '').trim();
  const isAssetType = (v) =>
    ['STOCK', 'STOCKS', 'EQ', 'EQUITY', 'MUTUAL_FUND', 'MUTUALFUND', 'MF'].includes(
      v.toUpperCase()
    );

  if (cols.length >= 6) {
    return {
      symbol: get(0),
      name: get(1),
      assetType: get(2) || 'STOCK',
      quantity: get(3),
      avgBuyPrice: get(4),
      currentPrice: get(5),
      asOfDate: get(6),
    };
  }
  if (cols.length === 5) {
    if (isAssetType(get(2))) {
      return {
        symbol: get(0),
        name: get(1),
        assetType: get(2),
        quantity: get(3),
        avgBuyPrice: get(4),
        currentPrice: '',
        asOfDate: '',
      };
    }
    return {
      symbol: get(0),
      name: get(1),
      assetType: 'STOCK',
      quantity: get(2),
      avgBuyPrice: get(3),
      currentPrice: get(4),
      asOfDate: '',
    };
  }
  if (cols.length === 4) {
    return {
      symbol: get(0),
      name: '',
      assetType: 'STOCK',
      quantity: get(1),
      avgBuyPrice: get(2),
      currentPrice: get(3),
      asOfDate: '',
    };
  }
  return {
    symbol: get(0),
    name: '',
    assetType: 'STOCK',
    quantity: get(1),
    avgBuyPrice: get(2),
    currentPrice: '',
    asOfDate: '',
  };
}

export const QuickHoldingsTab = ({
  isBusy,
  previewErrors = [],
  onPreviewHoldings,
  onClearPreview,
}) => {
  const [holdings, setHoldings] = useState([createEmptyHolding(), createEmptyHolding()]);
  const [dateOrder, setDateOrder] = useState('DMY');
  const [localError, setLocalError] = useState('');

  const errorByRowNumber = new Map();
  for (const err of previewErrors) {
    errorByRowNumber.set(err.lineNumber, err.message);
  }

  const updateCell = (index, field, value) => {
    onClearPreview();
    setLocalError('');
    setHoldings((prev) => prev.map((h, i) => (i === index ? { ...h, [field]: value } : h)));
  };

  const handleAddRow = () => {
    onClearPreview();
    setHoldings((prev) => [...prev, createEmptyHolding()]);
  };

  const handleRemoveRow = (index) => {
    onClearPreview();
    setHoldings((prev) => {
      if (prev.length === 1) return [createEmptyHolding()];
      return prev.filter((_, i) => i !== index);
    });
  };

  const handlePaste = (e) => {
    const text = e.clipboardData?.getData('text/plain') || '';
    if (!text.includes('\t') && !text.includes('\n')) {
      return;
    }
    const parsed = parseClipboardTable(text);
    if (parsed.length === 0) return;
    e.preventDefault();
    onClearPreview();
    setLocalError('');
    const mapped = parsed.map(mapPastedHoldingRow);
    setHoldings((prev) => [...prev.filter(isHoldingTouched), ...mapped]);
  };

  const handleValidate = () => {
    const populated = [];
    holdings.forEach((item, idx) => {
      if (isHoldingTouched(item)) {
        populated.push({
          rowNumber: idx + 1,
          symbol: item.symbol.trim(),
          name: item.name.trim(),
          assetType: item.assetType,
          quantity: item.quantity.trim(),
          avgBuyPrice: item.avgBuyPrice.trim(),
          currentPrice: item.currentPrice.trim(),
          asOfDate: item.asOfDate.trim(),
        });
      }
    });

    if (populated.length === 0) {
      setLocalError('Add at least one holding before previewing.');
      return;
    }

    setLocalError('');
    onPreviewHoldings({
      sourceLabel: 'Quick Holdings Setup',
      dayFirst: dateOrder === 'DMY',
      holdings: populated,
    });
  };

  return (
    <section className="bg-surface border border-rule rounded-sm p-6 mb-8 space-y-4">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold text-ink">
            Quick holdings setup (no trade history required)
          </h2>
          <p className="text-xs text-muted mt-0.5">
            Enter your current positions directly (or paste from a broker holdings table). PortSight creates opening{' '}
            <code>BUY</code> entries automatically. Leave Current Price blank to keep ₹0.00 until updated.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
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
            onClick={() => {
              onClearPreview();
              setLocalError('');
              setHoldings(SAMPLE_HOLDINGS.map((h) => ({ ...h })));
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
              setHoldings([createEmptyHolding()]);
            }}
            disabled={isBusy}
            className="bg-canvas text-muted border border-rule text-xs font-medium px-3 py-1.5 rounded-sm hover:text-ink transition-colors cursor-pointer"
          >
            Clear
          </button>
        </div>
      </div>

      {localError && (
        <div role="alert" className="p-3 border border-loss/40 bg-loss/5 text-sm text-loss rounded-sm">
          {localError}
        </div>
      )}

      <div onPaste={handlePaste} className="border border-rule rounded-sm overflow-x-auto">
        <table className="w-full text-left text-xs border-collapse min-w-[780px]">
          <thead>
            <tr className="border-b border-rule bg-canvas text-muted uppercase">
              <th className="py-2 px-2 w-10 text-center">#</th>
              <th className="py-2 px-2">Symbol *</th>
              <th className="py-2 px-2">Name</th>
              <th className="py-2 px-2">Asset Type *</th>
              <th className="py-2 px-2">Qty Held *</th>
              <th className="py-2 px-2">Avg Buy Price *</th>
              <th className="py-2 px-2">Current Price</th>
              <th className="py-2 px-2">As-of Date</th>
              <th className="py-2 px-2 w-12 text-right"></th>
            </tr>
          </thead>
          <tbody className="divide-y divide-rule">
            {holdings.map((item, idx) => {
              const rowErr = errorByRowNumber.get(idx + 1);
              return (
                <tr key={idx} className={rowErr ? 'bg-loss/5' : ''}>
                  <td className="py-1.5 px-2 text-center tabular-nums text-muted" title={rowErr || ''}>
                    {idx + 1}
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.symbol}
                      onChange={(e) => updateCell(idx, 'symbol', e.target.value)}
                      placeholder="INFY"
                      disabled={isBusy}
                      className="w-28 border border-rule bg-surface rounded-sm px-2 py-1 text-xs uppercase text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.name}
                      onChange={(e) => updateCell(idx, 'name', e.target.value)}
                      placeholder="Infosys Ltd"
                      disabled={isBusy}
                      className="w-36 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <select
                      value={item.assetType}
                      onChange={(e) => updateCell(idx, 'assetType', e.target.value)}
                      disabled={isBusy}
                      className="border border-rule bg-surface rounded-sm px-1.5 py-1 text-xs text-ink"
                    >
                      <option value="STOCK">STOCK</option>
                      <option value="MUTUAL_FUND">MUTUAL_FUND</option>
                    </select>
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.quantity}
                      onChange={(e) => updateCell(idx, 'quantity', e.target.value)}
                      placeholder="10"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-right tabular-nums text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.avgBuyPrice}
                      onChange={(e) => updateCell(idx, 'avgBuyPrice', e.target.value)}
                      placeholder="1500.00"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-right tabular-nums text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.currentPrice}
                      onChange={(e) => updateCell(idx, 'currentPrice', e.target.value)}
                      placeholder="Optional"
                      disabled={isBusy}
                      className="w-24 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-right tabular-nums text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-1.5">
                    <input
                      type="text"
                      value={item.asOfDate}
                      onChange={(e) => updateCell(idx, 'asOfDate', e.target.value)}
                      placeholder="Today"
                      disabled={isBusy}
                      className="w-28 border border-rule bg-surface rounded-sm px-2 py-1 text-xs text-ink focus:outline-none focus:border-accent"
                    />
                  </td>
                  <td className="py-1.5 px-2 text-right">
                    <button
                      type="button"
                      onClick={() => handleRemoveRow(idx)}
                      disabled={isBusy}
                      title="Delete holding"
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
          + Add holding
        </button>

        <button
          type="button"
          id="preview-holdings-btn"
          onClick={handleValidate}
          disabled={isBusy}
          className="bg-accent text-surface text-sm font-medium px-4 py-2 rounded-sm hover:opacity-95 transition-opacity cursor-pointer disabled:opacity-40"
        >
          {isBusy ? 'Validating...' : 'Validate & preview holdings'}
        </button>
      </div>
    </section>
  );
};

export default QuickHoldingsTab;
