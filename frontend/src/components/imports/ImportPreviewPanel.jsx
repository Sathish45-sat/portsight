import { formatCurrency, formatDate, formatQuantity } from '../../utils/formatters';

export const ImportPreviewPanel = ({
  preview,
  canConfirm,
  isCommitting,
  onConfirm,
}) => {
  if (!preview) return null;

  const previewRows = preview.previewRows || [];
  const visibleRows = previewRows.slice(0, 100);
  const skippedRows = preview.skippedRows || [];
  const visibleSkipped = skippedRows.slice(0, 100);
  const skippedCount = preview.skippedCount ?? skippedRows.length;

  return (
    <section
      id="import-preview-panel"
      className="bg-surface border border-rule rounded-sm p-6 mb-8 space-y-6"
    >
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 border-b border-rule pb-4">
        <div>
          <h2 className="text-base font-semibold text-ink">
            Preview: {preview.fileName}
          </h2>
          <p className="text-xs text-muted mt-0.5">
            Review summary, skipped duplicates, parsed transactions, and any row errors before confirming. Nothing has been saved yet.
          </p>
        </div>
        <button
          type="button"
          id="confirm-import-btn"
          onClick={onConfirm}
          disabled={!canConfirm}
          className="bg-accent text-surface text-sm font-medium px-4 py-2 rounded-sm hover:opacity-95 transition-opacity cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
        >
          {isCommitting
            ? 'Importing...'
            : skippedCount > 0
              ? `Confirm import (${preview.validRows} new, ${skippedCount} skipped)`
              : `Confirm import (${preview.validRows} rows)`}
        </button>
      </div>

      <div className="grid grid-cols-2 sm:grid-cols-5 gap-4">
        <div className="border border-rule p-3 rounded-sm">
          <span className="text-xs text-muted block">Total rows</span>
          <span className="text-xl font-serif text-ink tabular-nums">{preview.totalRows}</span>
        </div>
        <div className="border border-rule p-3 rounded-sm">
          <span className="text-xs text-muted block">New valid</span>
          <span className="text-xl font-serif text-gain tabular-nums">{preview.validRows}</span>
        </div>
        <div className="border border-rule p-3 rounded-sm">
          <span className="text-xs text-muted block">Skipped</span>
          <span className="text-xl font-serif text-muted tabular-nums">{skippedCount}</span>
        </div>
        <div className="border border-rule p-3 rounded-sm">
          <span className="text-xs text-muted block">Errors</span>
          <span
            className={`text-xl font-serif tabular-nums ${
              preview.errorCount > 0 ? 'text-loss' : 'text-ink'
            }`}
          >
            {preview.errorCount}
          </span>
        </div>
        <div className="border border-rule p-3 rounded-sm">
          <span className="text-xs text-muted block">New assets</span>
          <span className="text-xl font-serif text-ink tabular-nums">
            {preview.newAssets?.length || 0}
          </span>
        </div>
      </div>

      {preview.newAssets?.length > 0 && (
        <div className="text-xs text-muted border border-rule p-3 rounded-sm bg-canvas">
          <span className="font-medium text-ink">
            Assets to be created:{' '}
          </span>
          {preview.newAssets.join(', ')}
        </div>
      )}

      {skippedCount > 0 && (
        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">
              {skippedCount} already imported, skipped
            </h3>
            {skippedRows.length > 100 && (
              <span className="text-xs text-muted">
                Showing first 100 of {skippedRows.length} skipped rows
              </span>
            )}
          </div>
          <div className="border border-rule rounded-sm overflow-x-auto max-h-56 overflow-y-auto">
            <table className="w-full text-left text-xs border-collapse">
              <thead>
                <tr className="border-b border-rule bg-canvas text-muted uppercase">
                  <th className="py-2 px-3">Row</th>
                  <th className="py-2 px-3">Date</th>
                  <th className="py-2 px-3">Symbol</th>
                  <th className="py-2 px-3">Side</th>
                  <th className="py-2 px-3 text-right">Qty</th>
                  <th className="py-2 px-3 text-right">Price</th>
                  <th className="py-2 px-3">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-rule">
                {visibleSkipped.map((row, idx) => (
                  <tr key={`skip-${row.lineNumber}-${idx}`} className="text-muted">
                    <td className="py-2 px-3 tabular-nums">#{row.lineNumber}</td>
                    <td className="py-2 px-3 whitespace-nowrap">{formatDate(row.transactionDate)}</td>
                    <td className="py-2 px-3 font-medium text-ink whitespace-nowrap">{row.symbol}</td>
                    <td className="py-2 px-3 whitespace-nowrap">{row.transactionType}</td>
                    <td className="py-2 px-3 text-right tabular-nums">{formatQuantity(row.quantity)}</td>
                    <td className="py-2 px-3 text-right tabular-nums">{formatCurrency(row.pricePerUnit)}</td>
                    <td className="py-2 px-3">{row.reason}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {preview.errors?.length > 0 && (
        <div className="space-y-2">
          <h3 className="text-xs font-semibold uppercase tracking-wider text-loss">
            Row errors (resolve highlighted rows and preview again to enable confirm)
          </h3>
          <div className="border border-loss/40 rounded-sm overflow-x-auto max-h-64 overflow-y-auto">
            <table className="w-full text-left text-sm border-collapse">
              <thead>
                <tr className="border-b border-loss/30 bg-loss/5 text-xs text-loss uppercase">
                  <th className="py-2 px-3 w-24">Row</th>
                  <th className="py-2 px-3">Reason</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-rule">
                {preview.errors.map((err, idx) => (
                  <tr key={`${err.lineNumber}-${idx}`}>
                    <td className="py-2 px-3 font-medium tabular-nums text-ink">
                      Row {err.lineNumber}
                    </td>
                    <td className="py-2 px-3 text-loss">{err.message}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {visibleRows.length > 0 && (
        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">
              Valid new transactions ready to import ({previewRows.length})
            </h3>
            {previewRows.length > 100 && (
              <span className="text-xs text-muted">
                Showing first 100 of {previewRows.length} rows
              </span>
            )}
          </div>
          <div className="border border-rule rounded-sm overflow-x-auto max-h-72 overflow-y-auto">
            <table className="w-full text-left text-xs border-collapse">
              <thead>
                <tr className="border-b border-rule bg-canvas text-muted uppercase">
                  <th className="py-2 px-3">Row</th>
                  <th className="py-2 px-3">Date</th>
                  <th className="py-2 px-3">Symbol</th>
                  <th className="py-2 px-3">Name</th>
                  <th className="py-2 px-3">Asset</th>
                  <th className="py-2 px-3">Side</th>
                  <th className="py-2 px-3 text-right">Qty</th>
                  <th className="py-2 px-3 text-right">Price</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-rule">
                {visibleRows.map((row, idx) => (
                  <tr key={`${row.lineNumber}-${row.symbol}-${idx}`} className="hover:bg-slate-50">
                    <td className="py-2 px-3 tabular-nums text-muted">#{row.lineNumber}</td>
                    <td className="py-2 px-3 whitespace-nowrap text-ink">
                      {formatDate(row.transactionDate)}
                    </td>
                    <td className="py-2 px-3 font-semibold text-ink whitespace-nowrap">
                      {row.symbol}
                      {row.newAsset && (
                        <span className="ml-1.5 inline-block px-1 py-0.5 text-[10px] font-medium bg-canvas border border-rule text-accent rounded-xs">
                          New
                        </span>
                      )}
                    </td>
                    <td className="py-2 px-3 text-muted max-w-[160px] truncate" title={row.assetName}>
                      {row.assetName}
                    </td>
                    <td className="py-2 px-3 text-muted whitespace-nowrap">
                      {row.assetType === 'MUTUAL_FUND' ? 'Mutual Fund' : 'Stock'}
                    </td>
                    <td
                      className={`py-2 px-3 font-medium whitespace-nowrap ${
                        row.transactionType === 'BUY' ? 'text-gain' : 'text-loss'
                      }`}
                    >
                      {row.transactionType}
                    </td>
                    <td className="py-2 px-3 text-right tabular-nums text-ink">
                      {formatQuantity(row.quantity)}
                    </td>
                    <td className="py-2 px-3 text-right tabular-nums text-ink">
                      {formatCurrency(row.pricePerUnit)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </section>
  );
};

export default ImportPreviewPanel;
