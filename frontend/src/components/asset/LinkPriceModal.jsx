import { useState, useEffect } from 'react';
import assetApi from '../../api/assetApi';
import { formatCurrency, formatDate } from '../../utils/formatters';

export const LinkPriceModal = ({ asset, onConfirmLink, onClose }) => {
  const isMutualFund = asset?.assetType === 'MUTUAL_FUND';
  const defaultQuery = isMutualFund
    ? (asset?.name && asset.name !== asset.symbol ? asset.name : asset?.symbol || '')
    : (asset?.providerSymbol || asset?.symbol || '');

  const [query, setQuery] = useState(defaultQuery);
  const [results, setResults] = useState([]);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState('');
  const [selectedMatch, setSelectedMatch] = useState(null);
  const [submitting, setSubmitting] = useState(false);

  const runSearch = async (searchTerm) => {
    const trimmed = searchTerm.trim();
    if (!trimmed) {
      setSearchError(
        isMutualFund
          ? 'Enter a scheme name, AMFI code, or ISIN to search.'
          : 'Enter an NSE/BSE ticker symbol (e.g. INFY or INFY.NS).'
      );
      return;
    }

    setSearching(true);
    setSearchError('');
    setSelectedMatch(null);
    try {
      const data = await assetApi.searchPrices(trimmed, asset.assetType);
      const list = Array.isArray(data) ? data : [];
      setResults(list);
      if (list.length === 0) {
        setSearchError(
          isMutualFund
            ? 'No matching AMFI mutual fund scheme found.'
            : 'No matching INR stock quote found on NSE/BSE (.NS / .BO).'
        );
      }
    } catch (err) {
      setSearchError(
        err.response?.data?.message || err.message || 'Unable to search live price sources.'
      );
    } finally {
      setSearching(false);
    }
  };

  useEffect(() => {
    if (defaultQuery) {
      runSearch(defaultQuery);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [asset?.id]);

  const handleConfirm = async () => {
    if (!selectedMatch) return;
    setSubmitting(true);
    setSearchError('');
    try {
      await onConfirmLink(asset.id, selectedMatch.providerSymbol);
      onClose();
    } catch (err) {
      setSearchError(
        err.response?.data?.message || err.message || 'Failed to link price source.'
      );
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      id="link-price-modal"
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-ink/20 backdrop-blur-[1px]"
    >
      <div className="w-full max-w-xl bg-surface border border-rule rounded-sm shadow-sm p-6 space-y-4">
        <div className="flex items-center justify-between pb-3 border-b border-rule">
          <div>
            <h2 className="text-base font-semibold text-ink">
              Link price feed for {asset.symbol}
            </h2>
            <p className="text-xs text-muted mt-0.5">
              {isMutualFund
                ? 'Search official AMFI NAVs by scheme name, code, or ISIN. Verify Direct vs Regular plan before confirming.'
                : 'Search Yahoo Finance NSE (.NS) / BSE (.BO) INR tickers and confirm the matched stock.'}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={submitting}
            className="text-muted hover:text-ink text-sm cursor-pointer disabled:opacity-50"
          >
            ✕
          </button>
        </div>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            runSearch(query);
          }}
          className="flex gap-2"
        >
          <input
            id="price-search-input"
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={
              isMutualFund ? 'e.g. Parag Parikh Flexi Cap Direct or 122639' : 'e.g. INFY or TCS.BO'
            }
            disabled={searching || submitting}
            className="flex-1 border border-rule bg-canvas rounded-sm px-3 py-1.5 text-sm text-ink focus:outline-none focus:border-accent"
          />
          <button
            id="price-search-submit-btn"
            type="submit"
            disabled={searching || submitting}
            className="bg-surface text-ink border border-rule text-sm font-medium px-3.5 py-1.5 rounded-sm hover:bg-slate-50 cursor-pointer disabled:opacity-50"
          >
            {searching ? 'Searching...' : 'Search'}
          </button>
        </form>

        {searchError && (
          <div role="alert" className="p-2.5 border border-loss/40 bg-loss/5 text-xs text-loss rounded-sm">
            {searchError}
          </div>
        )}

        {results.length > 0 && (
          <div className="border border-rule rounded-sm max-h-64 overflow-y-auto divide-y divide-rule">
            {results.map((item) => {
              const isSelected = selectedMatch?.providerSymbol === item.providerSymbol;
              return (
                <button
                  key={item.providerSymbol}
                  type="button"
                  onClick={() => setSelectedMatch(item)}
                  className={`w-full text-left p-3 transition-colors cursor-pointer ${
                    isSelected ? 'bg-accent/5 border-l-2 border-l-accent' : 'hover:bg-slate-50'
                  }`}
                >
                  <div className="flex items-start justify-between gap-3">
                    <div className="min-w-0">
                      <p className="text-sm font-medium text-ink break-words">
                        {item.name}
                      </p>
                      <div className="flex flex-wrap items-center gap-2 mt-1 text-[11px] text-muted">
                        <span className="font-mono text-ink bg-canvas border border-rule px-1.5 py-0.5 rounded-xs">
                          {item.providerSymbol}
                        </span>
                        {item.plan && (
                          <span className="border border-rule bg-canvas px-1.5 py-0.5 rounded-xs">
                            {item.plan}
                          </span>
                        )}
                        {item.option && (
                          <span className="border border-rule bg-canvas px-1.5 py-0.5 rounded-xs">
                            {item.option}
                          </span>
                        )}
                        {item.isin && <span>ISIN: {item.isin}</span>}
                      </div>
                    </div>

                    <div className="text-right shrink-0">
                      <span className="text-sm font-semibold tabular-nums text-ink block">
                        {formatCurrency(item.latestNav)}
                      </span>
                      <span className="text-[11px] text-muted">
                        as of {formatDate(item.asOf)}
                      </span>
                    </div>
                  </div>
                </button>
              );
            })}
          </div>
        )}

        {selectedMatch && (
          <div className="p-3 border border-accent/30 bg-canvas rounded-sm text-xs text-ink">
            Confirm linking <span className="font-semibold">{asset.symbol}</span> to{' '}
            <span className="font-semibold">{selectedMatch.name}</span> (
            <span className="font-mono">{selectedMatch.providerSymbol}</span>) at{' '}
            <span className="font-semibold tabular-nums">
              {formatCurrency(selectedMatch.latestNav)}
            </span>{' '}
            as of {formatDate(selectedMatch.asOf)} and enable <span className="font-semibold">AUTO</span> sync?
          </div>
        )}

        <div className="flex items-center justify-end gap-2 pt-3 border-t border-rule">
          <button
            type="button"
            onClick={onClose}
            disabled={submitting}
            className="text-sm text-muted hover:text-ink px-3 py-1.5 border border-rule rounded-sm cursor-pointer disabled:opacity-50"
          >
            Cancel
          </button>
          <button
            id="confirm-link-price-btn"
            type="button"
            onClick={handleConfirm}
            disabled={!selectedMatch || submitting}
            className="bg-accent text-surface text-sm font-medium px-4 py-1.5 rounded-sm hover:opacity-95 disabled:opacity-40 cursor-pointer"
          >
            {submitting ? 'Linking...' : 'Confirm & enable AUTO'}
          </button>
        </div>
      </div>
    </div>
  );
};

export default LinkPriceModal;
