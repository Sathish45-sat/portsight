import { useState, useEffect, useCallback } from 'react';
import { useParams, Link } from 'react-router-dom';
import Navbar from '../components/Navbar';
import ImportPreviewPanel from '../components/imports/ImportPreviewPanel';
import SmartFileImportTab from '../components/imports/SmartFileImportTab';
import SpreadsheetGridTab from '../components/imports/SpreadsheetGridTab';
import QuickHoldingsTab from '../components/imports/QuickHoldingsTab';
import portfolioApi from '../api/portfolioApi';
import importApi from '../api/importApi';
import { formatDate } from '../utils/formatters';

const SAMPLE_TEMPLATE_CSV = [
  'date,symbol,name,assetType,type,quantity,price,externalId',
  '2026-10-01T10:00:00,INFY,Infosys Ltd,STOCK,BUY,10,1500.00,INFY-BUY-1',
  '2026-10-05T14:30:00,INFY,Infosys Ltd,STOCK,SELL,4,1650.00,INFY-SELL-1',
  '2026-10-10,PPFAS_FLEXI,Parag Parikh Flexi Cap,MUTUAL_FUND,BUY,25.5,82.45,',
].join('\n');

const TABS = [
  { id: 'file', label: 'Excel / CSV + Column Mapper' },
  { id: 'holdings', label: 'Quick Holdings Setup' },
  { id: 'grid', label: 'Copy-Paste Grid' },
];

export const PortfolioImport = () => {
  const { id } = useParams();
  const portfolioId = id ? Number(id) : null;

  const [activeTab, setActiveTab] = useState('file');
  const [portfolio, setPortfolio] = useState(null);
  const [batches, setBatches] = useState([]);
  const [batchesLoading, setBatchesLoading] = useState(true);

  const [pendingCommit, setPendingCommit] = useState(null);
  const [preview, setPreview] = useState(null);
  const [commitResult, setCommitResult] = useState(null);
  const [errorMessage, setErrorMessage] = useState('');
  const [isPreviewing, setIsPreviewing] = useState(false);
  const [isCommitting, setIsCommitting] = useState(false);

  const loadInitialData = useCallback(async () => {
    if (!portfolioId) return;
    setBatchesLoading(true);
    try {
      const [portfolioData, batchList] = await Promise.all([
        portfolioApi.getById(portfolioId),
        importApi.getBatches(portfolioId),
      ]);
      setPortfolio(portfolioData);
      setBatches(Array.isArray(batchList) ? batchList : []);
    } catch (err) {
      setErrorMessage(
        err.response?.data?.message || err.message || 'Unable to load portfolio import data.'
      );
    } finally {
      setBatchesLoading(false);
    }
  }, [portfolioId]);

  useEffect(() => {
    loadInitialData();
  }, [loadInitialData]);

  const clearPreviewState = useCallback(() => {
    setPreview(null);
    setPendingCommit(null);
    setErrorMessage('');
  }, []);

  const handleTabChange = (tabId) => {
    setActiveTab(tabId);
    clearPreviewState();
    setCommitResult(null);
  };

  const runStructuredPreview = async (kind, payload) => {
    if (!portfolioId) return;
    setIsPreviewing(true);
    setErrorMessage('');
    setCommitResult(null);
    try {
      const data =
        kind === 'holdings'
          ? await importApi.previewHoldings(portfolioId, payload)
          : await importApi.previewRows(portfolioId, payload);
      setPreview(data);
      setPendingCommit({ kind, payload });
    } catch (err) {
      setPreview(null);
      setPendingCommit(null);
      setErrorMessage(
        err.response?.data?.message || err.message || 'Unable to validate import rows.'
      );
    } finally {
      setIsPreviewing(false);
    }
  };

  const handleConfirmImport = async () => {
    if (!pendingCommit || !preview || preview.errorCount > 0 || preview.validRows === 0) {
      return;
    }

    setIsCommitting(true);
    setErrorMessage('');
    try {
      const result =
        pendingCommit.kind === 'holdings'
          ? await importApi.commitHoldings(portfolioId, pendingCommit.payload)
          : await importApi.commitRows(portfolioId, pendingCommit.payload);
      setCommitResult(result);
      setPreview(null);
      setPendingCommit(null);
      const updatedBatches = await importApi.getBatches(portfolioId);
      setBatches(Array.isArray(updatedBatches) ? updatedBatches : []);
    } catch (err) {
      setErrorMessage(
        err.response?.data?.message || err.message || 'Import failed. No transactions were saved.'
      );
    } finally {
      setIsCommitting(false);
    }
  };

  const handleDownloadTemplate = () => {
    const blob = new Blob([SAMPLE_TEMPLATE_CSV], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'portsight-transactions-template.csv';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  };

  const canConfirm =
    Boolean(pendingCommit) &&
    Boolean(preview) &&
    preview.errorCount === 0 &&
    (preview.validRows > 0 || (preview.skippedCount ?? 0) > 0) &&
    !isPreviewing &&
    !isCommitting;

  const isBusy = isPreviewing || isCommitting;

  return (
    <div className="min-h-screen bg-canvas flex flex-col">
      <Navbar />

      <main className="flex-1 max-w-5xl w-full mx-auto px-4 sm:px-6 lg:px-8 py-8 sm:py-10">
        {/* Header */}
        <div className="mb-6 border-b border-rule pb-5">
          <div className="mb-3">
            <Link
              to={`/portfolios/${id}`}
              className="text-xs font-medium text-muted hover:text-ink transition-colors inline-flex items-center gap-1"
            >
              &larr; Back to {portfolio?.name || 'portfolio'}
            </Link>
          </div>

          <div>
            <h1 className="font-serif text-3xl text-ink tracking-tight">
              Import portfolio data
            </h1>
            <p className="text-sm text-muted mt-1">
              Upload any broker Excel/CSV with visual column mapping, paste rows from Google Sheets, or add current holdings directly.
            </p>
          </div>

          {/* Mode Tabs */}
          <div className="flex flex-wrap gap-2 mt-5" role="tablist" aria-label="Import modes">
            {TABS.map((tab) => {
              const selected = activeTab === tab.id;
              return (
                <button
                  key={tab.id}
                  id={`import-tab-${tab.id}`}
                  role="tab"
                  aria-selected={selected}
                  type="button"
                  onClick={() => handleTabChange(tab.id)}
                  disabled={isBusy}
                  className={`px-3.5 py-2 text-xs sm:text-sm font-medium rounded-sm border transition-colors cursor-pointer ${
                    selected
                      ? 'bg-accent text-surface border-accent'
                      : 'bg-surface text-ink border-rule hover:bg-slate-50'
                  }`}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>
        </div>

        {errorMessage && (
          <div role="alert" className="mb-6 p-3 border border-loss/40 bg-loss/5 text-sm text-loss rounded-sm">
            {errorMessage}
          </div>
        )}

        {/* Active Tab Workspace */}
        {activeTab === 'file' && (
          <SmartFileImportTab
            isBusy={isBusy}
            onPreviewRows={(payload) => runStructuredPreview('rows', payload)}
            onDownloadTemplate={handleDownloadTemplate}
            onClearPreview={clearPreviewState}
          />
        )}

        {activeTab === 'holdings' && (
          <QuickHoldingsTab
            isBusy={isBusy}
            previewErrors={preview?.errors || []}
            onPreviewHoldings={(payload) => runStructuredPreview('holdings', payload)}
            onClearPreview={clearPreviewState}
          />
        )}

        {activeTab === 'grid' && (
          <SpreadsheetGridTab
            isBusy={isBusy}
            previewErrors={preview?.errors || []}
            onPreviewRows={(payload) => runStructuredPreview('rows', payload)}
            onClearPreview={clearPreviewState}
          />
        )}

        {/* Commit Success Summary */}
        {commitResult && (
          <section
            id="import-success-summary"
            className="bg-surface border border-gain/40 rounded-sm p-6 mb-8 space-y-3"
          >
            <h2 className="text-base font-semibold text-gain">
              Import completed
            </h2>
            <p className="text-sm text-ink">
              Imported <span className="font-medium tabular-nums">{commitResult.rowsImported}</span>{' '}
              {commitResult.rowsImported === 1 ? 'entry' : 'entries'}
              {(commitResult.rowsSkipped ?? commitResult.skippedCount ?? 0) > 0 && (
                <>
                  {' '}and skipped{' '}
                  <span className="font-medium tabular-nums">
                    {commitResult.rowsSkipped ?? commitResult.skippedCount}
                  </span>{' '}
                  already imported
                </>
              )}{' '}
              from <span className="font-medium">{commitResult.fileName}</span> (Batch #{commitResult.importBatchId}).
            </p>
            {commitResult.newAssets?.length > 0 && (
              <p className="text-xs text-muted">
                Created new assets: {commitResult.newAssets.join(', ')}. Update any ₹0.00 market prices on the portfolio page for live valuation.
              </p>
            )}
            <div className="flex items-center gap-3 pt-2">
              <Link
                to={`/portfolios/${id}`}
                className="bg-accent text-surface text-sm font-medium px-3.5 py-1.5 rounded-sm hover:opacity-95 transition-opacity"
              >
                View holdings
              </Link>
              <Link
                to={`/dashboard?portfolioId=${id}`}
                className="bg-surface text-ink border border-rule text-sm font-medium px-3.5 py-1.5 rounded-sm hover:bg-slate-50 transition-colors"
              >
                View dashboard
              </Link>
            </div>
          </section>
        )}

        {/* Dry-Run Preview */}
        <ImportPreviewPanel
          preview={preview}
          canConfirm={canConfirm}
          isCommitting={isCommitting}
          onConfirm={handleConfirmImport}
        />

        {/* Past Import Batches */}
        <section className="space-y-3">
          <h2 className="text-sm font-semibold text-ink">
            Past imports
          </h2>

          {batchesLoading ? (
            <div className="p-6 border border-rule text-center text-sm text-muted">
              Loading import history...
            </div>
          ) : batches.length === 0 ? (
            <div className="p-6 border border-rule text-center text-sm text-muted">
              No imports recorded for this portfolio yet.
            </div>
          ) : (
            <div className="border border-rule bg-surface rounded-sm overflow-x-auto">
              <table className="w-full text-left text-sm border-collapse">
                <thead>
                  <tr className="border-b border-rule text-xs font-medium text-muted uppercase tracking-wider">
                    <th className="py-2.5 px-4">Batch</th>
                    <th className="py-2.5 px-4">Source / File name</th>
                    <th className="py-2.5 px-4 text-right">Imported</th>
                    <th className="py-2.5 px-4 text-right">Skipped</th>
                    <th className="py-2.5 px-4 text-right">Errors</th>
                    <th className="py-2.5 px-4 text-right">Imported on</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-rule">
                  {batches.map((batch) => (
                    <tr key={batch.id}>
                      <td className="py-2.5 px-4 tabular-nums text-muted">#{batch.id}</td>
                      <td className="py-2.5 px-4 font-medium text-ink">{batch.fileName}</td>
                      <td className="py-2.5 px-4 text-right tabular-nums text-gain">
                        {batch.rowsImported}
                      </td>
                      <td className="py-2.5 px-4 text-right tabular-nums text-muted">
                        {batch.rowsSkipped ?? 0}
                      </td>
                      <td className="py-2.5 px-4 text-right tabular-nums text-muted">
                        {batch.rowsErrored ?? 0}
                      </td>
                      <td className="py-2.5 px-4 text-right text-muted">
                        {formatDate(batch.createdAt)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      </main>
    </div>
  );
};

export default PortfolioImport;
