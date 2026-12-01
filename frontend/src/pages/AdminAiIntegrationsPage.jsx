import React, { useState } from 'react';
import {
  KeyRound,
  ShieldCheck,
  Copy,
  Check,
  AlertTriangle,
  Bot,
  Trash2,
  RefreshCw,
  ExternalLink,
  Lock,
  Activity
} from 'lucide-react';
import { ADMIN_API, getBackendOrigin } from '../services/api';

export default function AdminAiIntegrationsPage() {
  const [adminKeyInput, setAdminKeyInput] = useState('');
  const [verifiedAdminKey, setVerifiedAdminKey] = useState('');
  const [authError, setAuthError] = useState('');
  const [isLoading, setIsLoading] = useState(false);

  const [employees, setEmployees] = useState([]);
  const [selectedMemberId, setSelectedMemberId] = useState('emp2');
  const [clientType, setClientType] = useState('CHATGPT');
  const [label, setLabel] = useState('');

  const [tokens, setTokens] = useState([]);
  const [auditLogs, setAuditLogs] = useState([]);
  const [newlyGeneratedToken, setNewlyGeneratedToken] = useState(null);
  const [copiedKey, setCopiedKey] = useState('');
  const [actionError, setActionError] = useState('');

  const backendOrigin = getBackendOrigin();
  const openApiUrl = `${backendOrigin}/docs/openapi-ai.yaml`;
  const employeeGuideUrl = `${window.location.origin}/ai-integration/${selectedMemberId}`;

  const loadWorkspaceData = async (key, memberId = selectedMemberId) => {
    setIsLoading(true);
    setActionError('');
    try {
      const [empList, tokenList, logs] = await Promise.all([
        ADMIN_API.listEmployees(key),
        ADMIN_API.listEmployeeAiTokens(key, memberId),
        ADMIN_API.getAiAuditLogs(key, memberId),
      ]);
      setEmployees(empList || []);
      setTokens(tokenList || []);
      setAuditLogs(logs || []);
      return true;
    } catch (err) {
      const msg = err.response?.data?.message || err.message || 'Authentication failed';
      setActionError(msg);
      return false;
    } finally {
      setIsLoading(false);
    }
  };

  const handleAdminUnlock = async (e) => {
    e.preventDefault();
    setAuthError('');
    if (!adminKeyInput.trim()) {
      setAuthError('Please enter the Master Admin Key.');
      return;
    }
    const ok = await loadWorkspaceData(adminKeyInput.trim(), selectedMemberId);
    if (ok) {
      setVerifiedAdminKey(adminKeyInput.trim());
      setAdminKeyInput('');
    } else {
      setAuthError('Invalid Master Admin Key or backend unreachable.');
    }
  };

  const handleMemberChange = async (memberId) => {
    setSelectedMemberId(memberId);
    setNewlyGeneratedToken(null);
    if (verifiedAdminKey) {
      await loadWorkspaceData(verifiedAdminKey, memberId);
    }
  };

  const handleGenerateToken = async (e) => {
    e.preventDefault();
    setActionError('');
    setNewlyGeneratedToken(null);
    try {
      const res = await ADMIN_API.generateEmployeeAiToken(verifiedAdminKey, selectedMemberId, {
        clientType,
        label: label.trim() || undefined,
      });
      setNewlyGeneratedToken(res);
      setLabel('');
      await loadWorkspaceData(verifiedAdminKey, selectedMemberId);
    } catch (err) {
      setActionError(err.response?.data?.message || err.message || 'Failed to generate AI token');
    }
  };

  const handleRevokeOne = async (tokenId) => {
    setActionError('');
    try {
      await ADMIN_API.revokeAiToken(verifiedAdminKey, tokenId);
      await loadWorkspaceData(verifiedAdminKey, selectedMemberId);
    } catch (err) {
      setActionError(err.response?.data?.message || err.message || 'Failed to revoke AI token');
    }
  };

  const handleRevokeAll = async () => {
    setActionError('');
    try {
      await ADMIN_API.revokeAllEmployeeAiTokens(verifiedAdminKey, selectedMemberId);
      await loadWorkspaceData(verifiedAdminKey, selectedMemberId);
    } catch (err) {
      setActionError(err.response?.data?.message || err.message || 'Failed to revoke employee AI tokens');
    }
  };

  const copyToClipboard = (text, id) => {
    navigator.clipboard.writeText(text);
    setCopiedKey(id);
    setTimeout(() => setCopiedKey(''), 2000);
  };

  if (!verifiedAdminKey) {
    return (
      <div className="min-h-screen bg-crm-bg flex items-center justify-center p-4">
        <div className="w-full max-w-md bg-white rounded-2xl shadow-xl border border-gray-100 p-6 sm:p-8 space-y-5">
          <div className="flex items-center gap-3">
            <div className="w-11 h-11 rounded-xl bg-purple-100 text-crm-primary flex items-center justify-center">
              <Lock className="w-5 h-5" />
            </div>
            <div>
              <h1 className="text-lg font-bold text-crm-dark">Master Admin AI Portal</h1>
              <p className="text-xs text-crm-muted">Requires CRM_MASTER_ADMIN_KEY (in-memory only)</p>
            </div>
          </div>

          <form onSubmit={handleAdminUnlock} className="space-y-4">
            <div>
              <label className="block text-xs font-semibold text-gray-600 mb-1.5">
                Master Admin Key
              </label>
              <input
                type="password"
                value={adminKeyInput}
                onChange={(e) => setAdminKeyInput(e.target.value)}
                placeholder="Enter CRM_MASTER_ADMIN_KEY..."
                className="w-full px-3.5 py-2.5 text-sm rounded-xl border border-gray-200 focus:outline-none focus:ring-2 focus:ring-crm-primary/20 focus:border-crm-primary"
                autoComplete="off"
              />
            </div>

            {authError && (
              <div className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-xs text-rose-700 font-medium">
                {authError}
              </div>
            )}

            <button
              type="submit"
              disabled={isLoading}
              className="w-full py-2.5 rounded-xl bg-crm-primary text-white text-sm font-semibold hover:bg-crm-primary-hover transition disabled:opacity-60"
            >
              {isLoading ? 'Verifying...' : 'Unlock AI Integration Admin'}
            </button>
          </form>
        </div>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-crm-bg p-4 sm:p-8">
      <div className="max-w-5xl mx-auto space-y-6">
        {/* Header */}
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-11 h-11 rounded-xl bg-purple-100 text-crm-primary flex items-center justify-center">
              <ShieldCheck className="w-6 h-6" />
            </div>
            <div>
              <h1 className="text-xl font-bold text-crm-dark">APPZYS CRM — AI Integration Admin</h1>
              <p className="text-xs text-crm-muted">
                Provision, inspect, and revoke per-employee ChatGPT &amp; Antigravity credentials
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              onClick={() => loadWorkspaceData(verifiedAdminKey, selectedMemberId)}
              className="flex items-center gap-1.5 px-3 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-700 hover:bg-gray-50"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              Refresh
            </button>
            <button
              onClick={() => {
                setVerifiedAdminKey('');
                setNewlyGeneratedToken(null);
              }}
              className="px-3 py-2 rounded-xl bg-gray-100 text-xs font-semibold text-gray-700 hover:bg-gray-200"
            >
              Lock Portal
            </button>
          </div>
        </div>

        {actionError && (
          <div className="p-3.5 rounded-xl bg-rose-50 border border-rose-200 text-xs text-rose-700 font-medium">
            {actionError}
          </div>
        )}

        {/* Generate Form + Integration URLs */}
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <form onSubmit={handleGenerateToken} className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-4">
            <div className="flex items-center gap-2 text-sm font-bold text-crm-dark">
              <KeyRound className="w-4 h-4 text-crm-primary" />
              <span>Provision Employee AI Credential</span>
            </div>

            <div>
              <label className="block text-xs font-semibold text-gray-600 mb-1">Employee</label>
              <select
                value={selectedMemberId}
                onChange={(e) => handleMemberChange(e.target.value)}
                className="w-full px-3 py-2 text-sm rounded-xl border border-gray-200 bg-white focus:outline-none focus:ring-2 focus:ring-crm-primary/20"
              >
                {employees.length > 0 ? (
                  employees.map((emp) => (
                    <option key={emp.memberId} value={emp.memberId}>
                      {emp.memberId} — {emp.memberName} ({emp.status})
                    </option>
                  ))
                ) : (
                  <option value="emp2">emp2 — Madhan</option>
                )}
              </select>
            </div>

            <div>
              <label className="block text-xs font-semibold text-gray-600 mb-1">AI Client Type</label>
              <div className="grid grid-cols-2 gap-2">
                {['CHATGPT', 'ANTIGRAVITY'].map((type) => (
                  <button
                    key={type}
                    type="button"
                    onClick={() => setClientType(type)}
                    className={`py-2 px-3 rounded-xl text-xs font-semibold border transition ${
                      clientType === type
                        ? 'bg-purple-50 border-crm-primary text-crm-primary'
                        : 'border-gray-200 text-gray-600 hover:bg-gray-50'
                    }`}
                  >
                    {type}
                  </button>
                ))}
              </div>
            </div>

            <div>
              <label className="block text-xs font-semibold text-gray-600 mb-1">Credential Label (Optional)</label>
              <input
                type="text"
                value={label}
                onChange={(e) => setLabel(e.target.value)}
                placeholder={`e.g. Madhan ${clientType}`}
                className="w-full px-3 py-2 text-sm rounded-xl border border-gray-200 focus:outline-none focus:ring-2 focus:ring-crm-primary/20"
              />
            </div>

            <button
              type="submit"
              className="w-full py-2.5 rounded-xl bg-crm-primary text-white text-sm font-semibold hover:bg-crm-primary-hover transition"
            >
              Generate One-Time AI Token
            </button>
          </form>

          {/* Reference URLs Card */}
          <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-4">
            <div className="flex items-center gap-2 text-sm font-bold text-crm-dark">
              <Bot className="w-4 h-4 text-crm-primary" />
              <span>Integration URLs for {selectedMemberId}</span>
            </div>

            <div className="space-y-3">
              <div className="p-3 rounded-xl bg-gray-50 border border-gray-200">
                <div className="text-[11px] font-semibold text-gray-500 uppercase">Employee AI Guide URL</div>
                <div className="mt-1 flex items-center justify-between gap-2">
                  <code className="text-xs text-crm-dark break-all">{employeeGuideUrl}</code>
                  <button
                    type="button"
                    onClick={() => copyToClipboard(employeeGuideUrl, 'guide')}
                    className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600 shrink-0"
                    title="Copy Guide URL"
                  >
                    {copiedKey === 'guide' ? <Check className="w-4 h-4 text-emerald-600" /> : <Copy className="w-4 h-4" />}
                  </button>
                </div>
              </div>

              <div className="p-3 rounded-xl bg-gray-50 border border-gray-200">
                <div className="text-[11px] font-semibold text-gray-500 uppercase">OpenAPI 3.1 Specification URL</div>
                <div className="mt-1 flex items-center justify-between gap-2">
                  <code className="text-xs text-crm-dark break-all">{openApiUrl}</code>
                  <div className="flex items-center gap-1 shrink-0">
                    <a
                      href={openApiUrl}
                      target="_blank"
                      rel="noreferrer"
                      className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600"
                      title="Open OpenAPI YAML"
                    >
                      <ExternalLink className="w-4 h-4" />
                    </a>
                    <button
                      type="button"
                      onClick={() => copyToClipboard(openApiUrl, 'openapi')}
                      className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600"
                      title="Copy OpenAPI URL"
                    >
                      {copiedKey === 'openapi' ? <Check className="w-4 h-4 text-emerald-600" /> : <Copy className="w-4 h-4" />}
                    </button>
                  </div>
                </div>
              </div>
            </div>

            <div className="p-3 rounded-xl bg-purple-50 border border-purple-100 text-xs text-purple-900">
              Raw tokens are hashed with SHA-256 and displayed <strong>only once</strong> upon creation. Never pass tokens in URLs or query parameters.
            </div>
          </div>
        </div>

        {/* One-Time Token Reveal Banner */}
        {newlyGeneratedToken && (
          <div className="bg-amber-50 border border-amber-300 rounded-2xl p-5 space-y-3">
            <div className="flex items-center gap-2 text-amber-900 font-bold text-sm">
              <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0" />
              <span>Copy New {newlyGeneratedToken.clientType} Token Now — Shown Once Only</span>
            </div>
            <div className="flex items-center justify-between gap-3 bg-white p-3 rounded-xl border border-amber-200">
              <code className="text-xs sm:text-sm font-mono text-gray-900 break-all">
                {newlyGeneratedToken.rawToken}
              </code>
              <button
                type="button"
                onClick={() => copyToClipboard(newlyGeneratedToken.rawToken, 'rawToken')}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-crm-primary text-white text-xs font-semibold shrink-0"
              >
                {copiedKey === 'rawToken' ? <Check className="w-4 h-4" /> : <Copy className="w-4 h-4" />}
                {copiedKey === 'rawToken' ? 'Copied' : 'Copy'}
              </button>
            </div>
            <p className="text-xs text-amber-800">
              Bound to <strong>{newlyGeneratedToken.memberName} ({newlyGeneratedToken.memberId})</strong> • Token ID: <code>{newlyGeneratedToken.tokenId}</code>
            </p>
          </div>
        )}

        {/* Existing Credentials Table */}
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-4">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
            <h2 className="text-sm font-bold text-crm-dark">
              Provisioned AI Credentials ({selectedMemberId})
            </h2>
            {tokens.some((t) => !t.isRevoked) && (
              <button
                type="button"
                onClick={handleRevokeAll}
                className="px-3 py-1.5 rounded-xl bg-rose-50 text-rose-700 border border-rose-200 text-xs font-semibold hover:bg-rose-100"
              >
                Revoke All for {selectedMemberId}
              </button>
            )}
          </div>

          {tokens.length === 0 ? (
            <p className="text-xs text-crm-muted py-4">No AI credentials provisioned yet for {selectedMemberId}.</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-gray-100 text-gray-500 uppercase text-[11px]">
                    <th className="py-2 pr-3">Client</th>
                    <th className="py-2 pr-3">Label / Token ID</th>
                    <th className="py-2 pr-3">Status</th>
                    <th className="py-2 pr-3">Last Used</th>
                    <th className="py-2 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-gray-100">
                  {tokens.map((t) => (
                    <tr key={t.tokenId}>
                      <td className="py-3 pr-3 font-semibold text-crm-dark">{t.clientType}</td>
                      <td className="py-3 pr-3">
                        <div className="font-medium text-gray-900">{t.label}</div>
                        <div className="text-[11px] text-gray-400 font-mono">{t.tokenId}</div>
                      </td>
                      <td className="py-3 pr-3">
                        {t.isRevoked ? (
                          <span className="px-2 py-0.5 rounded-full bg-rose-50 text-rose-700 font-semibold">REVOKED</span>
                        ) : (
                          <span className="px-2 py-0.5 rounded-full bg-emerald-50 text-emerald-700 font-semibold">ACTIVE</span>
                        )}
                      </td>
                      <td className="py-3 pr-3 text-gray-500">
                        {t.lastUsedAt ? new Date(t.lastUsedAt).toLocaleString() : 'Never'}
                      </td>
                      <td className="py-3 text-right">
                        {!t.isRevoked && (
                          <button
                            type="button"
                            onClick={() => handleRevokeOne(t.tokenId)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-rose-600 hover:bg-rose-50 font-semibold"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                            Revoke
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Recent Audit Logs */}
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-3">
          <div className="flex items-center gap-2 text-sm font-bold text-crm-dark">
            <Activity className="w-4 h-4 text-crm-primary" />
            <span>Recent AI Audit Activity ({selectedMemberId})</span>
          </div>
          {auditLogs.length === 0 ? (
            <p className="text-xs text-crm-muted">No AI audit events recorded yet.</p>
          ) : (
            <div className="space-y-2 max-h-64 overflow-y-auto">
              {auditLogs.map((log) => (
                <div key={log.id} className="p-2.5 rounded-xl bg-gray-50 border border-gray-100 text-xs flex flex-col sm:flex-row sm:items-center justify-between gap-1">
                  <div>
                    <span className="font-semibold text-crm-primary">{log.action}</span>
                    <span className="text-gray-400 mx-1.5">•</span>
                    <span className="text-gray-800">{log.summary}</span>
                  </div>
                  <div className="text-[11px] text-gray-400 shrink-0">
                    {log.clientType || log.agentId} • {log.outcome || 'SUCCESS'}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
