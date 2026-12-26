import { useState, useEffect, useCallback } from 'react';
import dashboardApi from '../api/dashboardApi';

const POLL_INTERVAL_MS = 45_000;

export const useDashboard = (portfolioId) => {
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const fetchDashboard = useCallback(
    async ({ silent = false } = {}) => {
      if (!portfolioId) {
        setData(null);
        setLoading(false);
        return;
      }

      if (!silent) {
        setLoading(true);
        setError(null);
      }
      try {
        const responseData = await dashboardApi.getDashboard(portfolioId);
        setData(responseData);
        setError(null);
      } catch (err) {
        if (!silent) {
          const message =
            err.response?.data?.message ||
            err.message ||
            'Unable to load dashboard data. Check your connection and try again.';
          setError(message);
        }
      } finally {
        if (!silent) {
          setLoading(false);
        }
      }
    },
    [portfolioId]
  );

  useEffect(() => {
    fetchDashboard({ silent: false });
  }, [fetchDashboard]);

  // Poll every 45s while tab is visible; pause when hidden and cleanup on unmount
  useEffect(() => {
    if (!portfolioId) return undefined;

    let timerId = null;

    const startPolling = () => {
      if (timerId !== null) return;
      if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
        return;
      }
      timerId = setInterval(() => {
        if (typeof document === 'undefined' || document.visibilityState === 'visible') {
          fetchDashboard({ silent: true });
        }
      }, POLL_INTERVAL_MS);
    };

    const stopPolling = () => {
      if (timerId !== null) {
        clearInterval(timerId);
        timerId = null;
      }
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'visible') {
        fetchDashboard({ silent: true });
        startPolling();
      } else {
        stopPolling();
      }
    };

    startPolling();
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', handleVisibilityChange);
    }

    return () => {
      stopPolling();
      if (typeof document !== 'undefined') {
        document.removeEventListener('visibilitychange', handleVisibilityChange);
      }
    };
  }, [portfolioId, fetchDashboard]);

  return {
    data,
    loading,
    error,
    refetch: () => fetchDashboard({ silent: false }),
  };
};

export default useDashboard;
