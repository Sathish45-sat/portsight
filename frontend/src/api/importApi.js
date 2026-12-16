import axiosInstance from './axiosInstance';

export const importApi = {
  preview: async (portfolioId, file) => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports?dryRun=true`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return response.data;
  },

  commit: async (portfolioId, file) => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports?dryRun=false`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return response.data;
  },

  previewRows: async (portfolioId, payload) => {
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports/rows?dryRun=true`,
      payload
    );
    return response.data;
  },

  commitRows: async (portfolioId, payload) => {
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports/rows?dryRun=false`,
      payload
    );
    return response.data;
  },

  previewHoldings: async (portfolioId, payload) => {
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports/holdings?dryRun=true`,
      payload
    );
    return response.data;
  },

  commitHoldings: async (portfolioId, payload) => {
    const response = await axiosInstance.post(
      `/api/portfolios/${portfolioId}/imports/holdings?dryRun=false`,
      payload
    );
    return response.data;
  },

  getBatches: async (portfolioId) => {
    const response = await axiosInstance.get(`/api/portfolios/${portfolioId}/imports`);
    return response.data;
  },
};

export default importApi;
