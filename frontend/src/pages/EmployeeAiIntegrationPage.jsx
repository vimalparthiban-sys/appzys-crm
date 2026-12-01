import React, { useState } from 'react';
import { useParams } from 'react-router-dom';
import {
  Bot,
  ShieldCheck,
  Terminal,
  ExternalLink,
  Copy,
  Check,
  AlertCircle,
  BookOpen
} from 'lucide-react';
import { AUTH_STORAGE_KEYS, getBackendOrigin } from '../services/api';

export default function EmployeeAiIntegrationPage() {
  const { memberId } = useParams();
  const [copiedId, setCopiedId] = useState('');

  const authenticatedMemberId = localStorage.getItem(AUTH_STORAGE_KEYS.MEMBER_ID) || '';
  const targetId = memberId || authenticatedMemberId || 'emp2';
  const backendOrigin = getBackendOrigin();
  const openApiUrl = `${backendOrigin}/docs/openapi-ai.yaml`;
  const remoteMcpUrl = `${backendOrigin}/api/ai/mcp`;

  if (!authenticatedMemberId || authenticatedMemberId.toLowerCase() !== targetId.toLowerCase()) {
    return (
      <div className="max-w-lg mx-auto mt-12 bg-white rounded-2xl border border-rose-200 shadow-soft p-6 text-center space-y-3">
        <AlertCircle className="w-10 h-10 text-rose-600 mx-auto" />
        <h2 className="text-lg font-bold text-crm-dark">Access Restricted</h2>
        <p className="text-xs text-crm-muted">
          {authenticatedMemberId
            ? <>You are signed in as <strong>{authenticatedMemberId}</strong> and cannot view integration pages belonging to <strong>{targetId}</strong>.</>
            : <>An active CRM employee session for <strong>{targetId}</strong> is required to view this integration guide.</>}
        </p>
      </div>
    );
  }

  const copyText = (text, id) => {
    navigator.clipboard.writeText(text);
    setCopiedId(id);
    setTimeout(() => setCopiedId(''), 2000);
  };

  const curlHealthTest = `curl -X GET "${backendOrigin}/api/ai/dashboard/overview" \\
  -H "Authorization: Bearer <YOUR_${targetId.toUpperCase()}_AI_TOKEN>"`;

  const curlCreateLead = `curl -X POST "${backendOrigin}/api/ai/companies" \\
  -H "Authorization: Bearer <YOUR_${targetId.toUpperCase()}_AI_TOKEN>" \\
  -H "Content-Type: application/json" \\
  -d '{
    "name": "ABC Technologies",
    "officialWebsite": "https://abctech.example.com",
    "source": "LinkedIn",
    "notes": "Discovered via AI assistant"
  }'`;

  const mcpConfigExample = `{
  "mcpServers": {
    "appzys-crm": {
      "command": "node",
      "args": ["<PATH_TO_REPO>/appzys-crm-mcp/index.js"],
      "env": {
        "APPZYS_CRM_BASE_URL": "${backendOrigin}",
        "APPZYS_CRM_API_TOKEN": "<YOUR_${targetId.toUpperCase()}_ANTIGRAVITY_TOKEN>"
      }
    }
  }
}`;

  const endpoints = [
    { method: 'GET', path: '/api/ai/dashboard/overview', desc: 'Get today’s follow-ups, overdue tasks, and pipeline summary' },
    { method: 'GET', path: '/api/ai/companies/search?search=&status=', desc: 'Search companies (up to 50 results)' },
    { method: 'GET', path: '/api/ai/companies/{id}', desc: 'Get full company details, contacts, follow-ups, and activities' },
    { method: 'POST', path: '/api/ai/companies/check-duplicate', desc: 'Check duplicate company by name/website before creating' },
    { method: 'POST', path: '/api/ai/companies', desc: 'Create a new company lead with duplicate protection' },
    { method: 'PUT', path: '/api/ai/companies/{id}', desc: 'Update company name, website, contact person, email, or phone' },
    { method: 'PATCH', path: '/api/ai/companies/{id}/status', desc: 'Update company pipeline status (FOUND, CONTACTED, INTERESTED, etc.)' },
    { method: 'GET', path: '/api/ai/companies/{companyId}/contacts', desc: 'List all contacts for a company' },
    { method: 'POST', path: '/api/ai/companies/{companyId}/contacts', desc: 'Add a new contact person under a company' },
    { method: 'PUT', path: '/api/ai/companies/{companyId}/contacts/{contactId}', desc: 'Update an existing contact person' },
    { method: 'PATCH', path: '/api/ai/companies/{companyId}/contacts/{contactId}/status', desc: 'Update a contact person’s pipeline status' },
    { method: 'POST', path: '/api/ai/companies/{companyId}/follow-ups', desc: 'Schedule or reschedule a company follow-up' },
    { method: 'PATCH', path: '/api/ai/companies/{companyId}/follow-ups/{followUpId}/complete', desc: 'Mark an active follow-up as completed' },
    { method: 'POST', path: '/api/ai/companies/{companyId}/activities', desc: 'Log an outreach activity (CALL, EMAIL, MEETING, NOTE)' },
    { method: 'POST', path: '/api/ai/companies/{companyId}/contacts/{contactId}/activities', desc: 'Log a person-specific outreach activity' },
  ];

  return (
    <div className="max-w-5xl mx-auto space-y-6 pb-12">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div className="flex items-center gap-3.5">
          <div className="w-12 h-12 rounded-2xl bg-purple-100 text-crm-primary flex items-center justify-center shrink-0">
            <Bot className="w-6 h-6" />
          </div>
          <div>
            <div className="flex items-center gap-2 flex-wrap">
              <h1 className="text-xl font-bold text-crm-dark">APPZYS CRM — AI Integration Guide</h1>
              <span className="px-2.5 py-0.5 rounded-full bg-purple-100 text-crm-primary text-xs font-bold">
                {targetId === 'emp2' ? 'Madhan (emp2)' : targetId}
              </span>
            </div>
            <p className="text-xs text-crm-muted mt-1">
              Connect ChatGPT and Antigravity directly to your shared APPZYS CRM workspace using your personal, revocable AI credentials.
            </p>
          </div>
        </div>

        <a
          href={openApiUrl}
          target="_blank"
          rel="noreferrer"
          className="inline-flex items-center gap-1.5 px-4 py-2.5 rounded-xl bg-crm-primary text-white text-xs font-semibold hover:bg-crm-primary-hover shrink-0"
        >
          <ExternalLink className="w-4 h-4" />
          OpenAPI 3.1 YAML
        </a>
      </div>

      {/* Key Connection Details */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 space-y-2">
          <div className="text-xs font-semibold text-gray-500 uppercase">Production Backend Base URL</div>
          <div className="flex items-center justify-between gap-2 bg-gray-50 p-2.5 rounded-xl border border-gray-200">
            <code className="text-xs font-mono text-crm-dark break-all">{backendOrigin}</code>
            <button
              type="button"
              onClick={() => copyText(backendOrigin, 'baseUrl')}
              className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600"
            >
              {copiedId === 'baseUrl' ? <Check className="w-4 h-4 text-emerald-600" /> : <Copy className="w-4 h-4" />}
            </button>
          </div>
        </div>

        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 space-y-2">
          <div className="text-xs font-semibold text-gray-500 uppercase">OpenAPI 3.1 Specification URL</div>
          <div className="flex items-center justify-between gap-2 bg-gray-50 p-2.5 rounded-xl border border-gray-200">
            <code className="text-xs font-mono text-crm-dark break-all">{openApiUrl}</code>
            <button
              type="button"
              onClick={() => copyText(openApiUrl, 'specUrl')}
              className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600"
            >
              {copiedId === 'specUrl' ? <Check className="w-4 h-4 text-emerald-600" /> : <Copy className="w-4 h-4" />}
            </button>
          </div>
        </div>
      </div>

      {/* ChatGPT & Antigravity Setup */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-3">
          <div className="flex items-center gap-2 font-bold text-sm text-crm-dark">
            <BookOpen className="w-4 h-4 text-crm-primary" />
            <span>1. ChatGPT Integration Status &amp; Setup</span>
          </div>
          <ol className="list-decimal list-inside space-y-2 text-xs text-gray-700 leading-relaxed">
            <li>Remote MCP Endpoint: <code className="bg-gray-100 px-1.5 py-0.5 rounded break-all">{remoteMcpUrl}</code>.</li>
            <li><strong>Important ChatGPT UI Requirement:</strong> ChatGPT web/desktop custom MCP connectors (Plus/Pro Developer Mode or Business/Enterprise) require <strong>OAuth 2.1</strong> and do not accept pasted static Bearer tokens directly in the connector UI.</li>
            <li>Static Bearer token authentication (<code className="bg-gray-100 px-1 py-0.5 rounded">Authorization: Bearer &lt;TOKEN&gt;</code>) is supported via the OpenAI <strong>Responses API</strong>, an OAuth-to-Bearer proxy, or legacy Custom GPT Actions (OpenAPI 3.1, retiring Dec 11, 2026).</li>
            <li>If your ChatGPT plan restricts custom connectors or write actions, use <strong>Antigravity MCP</strong> for full read/create/update operations.</li>
          </ol>
        </div>

        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-3">
          <div className="flex items-center gap-2 font-bold text-sm text-crm-dark">
            <Terminal className="w-4 h-4 text-crm-primary" />
            <span>2. Antigravity MCP Setup</span>
          </div>
          <p className="text-xs text-gray-700 leading-relaxed">
            Configure the <code>appzys-crm-mcp</code> server in your local Antigravity MCP configuration using environment variables (never hardcode tokens):
          </p>
          <pre className="bg-gray-900 text-gray-100 p-3 rounded-xl text-[11px] overflow-x-auto">
            {mcpConfigExample}
          </pre>
        </div>
      </div>

      {/* Test Connection Examples */}
      <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-4">
        <div className="flex items-center gap-2 font-bold text-sm text-crm-dark">
          <Terminal className="w-4 h-4 text-crm-primary" />
          <span>Test Connection &amp; Example Requests</span>
        </div>

        <div className="space-y-3">
          <div>
            <div className="text-xs font-semibold text-gray-600 mb-1">Verify Authentication &amp; Dashboard Read</div>
            <pre className="bg-gray-900 text-gray-100 p-3 rounded-xl text-[11px] overflow-x-auto">{curlHealthTest}</pre>
          </div>
          <div>
            <div className="text-xs font-semibold text-gray-600 mb-1">Create a Company Lead (with Duplicate Check)</div>
            <pre className="bg-gray-900 text-gray-100 p-3 rounded-xl text-[11px] overflow-x-auto">{curlCreateLead}</pre>
          </div>
        </div>
      </div>

      {/* Supported Operations */}
      <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 sm:p-6 space-y-4">
        <div className="flex items-center justify-between">
          <h2 className="text-sm font-bold text-crm-dark">Supported AI Operations (/api/ai/**)</h2>
          <span className="text-[11px] font-semibold text-amber-700 bg-amber-50 px-2.5 py-1 rounded-full border border-amber-200">
            Delete operations disabled for AI safety
          </span>
        </div>
        <div className="divide-y divide-gray-100">
          {endpoints.map((ep) => (
            <div key={ep.method + ep.path} className="py-2.5 flex flex-col sm:flex-row sm:items-center justify-between gap-1 text-xs">
              <div className="flex items-center gap-2">
                <span className="px-2 py-0.5 rounded bg-purple-50 text-crm-primary font-bold text-[10px] w-14 text-center shrink-0">
                  {ep.method}
                </span>
                <code className="font-mono text-gray-900">{ep.path}</code>
              </div>
              <span className="text-gray-500">{ep.desc}</span>
            </div>
          ))}
        </div>
      </div>

      {/* Errors & Security Rules */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 space-y-2.5">
          <div className="flex items-center gap-2 font-bold text-sm text-crm-dark">
            <AlertCircle className="w-4 h-4 text-amber-600" />
            <span>HTTP Error Codes</span>
          </div>
          <ul className="text-xs text-gray-700 space-y-1.5">
            <li><strong>401 Unauthorized:</strong> Missing, invalid, expired, or revoked AI token.</li>
            <li><strong>403 Forbidden:</strong> AI tokens cannot access human-only or admin routes.</li>
            <li><strong>404 / 400 Not Found:</strong> Invalid company/contact/follow-up ID or invalid DTO field.</li>
            <li><strong>409 Conflict:</strong> Duplicate company detected by name or website.</li>
            <li><strong>429 Too Many Requests:</strong> Exceeded 60 requests/minute rate limit (check <code>Retry-After</code>).</li>
          </ul>
        </div>

        <div className="bg-white rounded-2xl border border-gray-100 shadow-soft p-5 space-y-2.5">
          <div className="flex items-center gap-2 font-bold text-sm text-crm-dark">
            <ShieldCheck className="w-4 h-4 text-emerald-600" />
            <span>Security &amp; Revocation Rules</span>
          </div>
          <ul className="text-xs text-gray-700 space-y-1.5">
            <li>Every AI request runs as <strong>{targetId}</strong> and is logged in <code>crm_ai_audit_logs</code>.</li>
            <li>Your website login session and AI tokens are separate credentials; never share AI tokens in public docs, git repos, or URLs.</li>
            <li>To revoke or replace a compromised token, ask your administrator to revoke it in <code>/admin/ai-integrations</code> and issue a new one-time token (effective within seconds).</li>
            <li>Revoking your employee account immediately invalidates all browser sessions and AI tokens.</li>
          </ul>
        </div>
      </div>
    </div>
  );
}
