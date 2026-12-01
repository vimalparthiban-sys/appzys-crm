#!/usr/bin/env node
/**
 * APPZYS CRM MCP Server (Zero-dependency stdio JSON-RPC 2.0)
 * Connects Antigravity to /api/ai/** using APPZYS_CRM_BASE_URL and APPZYS_CRM_API_TOKEN.
 */
import readline from 'node:readline';

const BASE_URL = (process.env.APPZYS_CRM_BASE_URL || 'https://appzys-crm-backend.onrender.com').replace(/\/$/, '');
const API_TOKEN = process.env.APPZYS_CRM_API_TOKEN || '';

async function callCrm(method, path, body = undefined) {
  if (!API_TOKEN) {
    throw new Error('APPZYS_CRM_API_TOKEN environment variable is not set.');
  }
  const res = await fetch(`${BASE_URL}${path}`, {
    method,
    headers: {
      'Authorization': `Bearer ${API_TOKEN}`,
      'Content-Type': 'application/json',
      'Accept': 'application/json',
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let parsed;
  try {
    parsed = text ? JSON.parse(text) : {};
  } catch {
    parsed = { raw: text };
  }
  if (!res.ok) {
    throw new Error(`CRM API ${res.status}: ${parsed.message || parsed.error || text}`);
  }
  return parsed;
}

const TOOLS = [
  {
    name: 'get_dashboard_overview',
    description: 'Get APPZYS CRM dashboard summary including pipeline breakdown and follow-ups.',
    inputSchema: { type: 'object', properties: {} },
  },
  {
    name: 'check_duplicate',
    description: 'Check whether a company already exists in APPZYS CRM by name or official website before creating it.',
    inputSchema: {
      type: 'object',
      required: ['name', 'officialWebsite'],
      properties: {
        name: { type: 'string' },
        officialWebsite: { type: 'string' },
        sourceUrl: { type: 'string' },
      },
    },
  },
  {
    name: 'search_companies',
    description: 'Search companies by keyword and/or pipeline status.',
    inputSchema: {
      type: 'object',
      properties: {
        search: { type: 'string' },
        status: { type: 'string' },
      },
    },
  },
  {
    name: 'get_company',
    description: 'Get full company details by company ID.',
    inputSchema: {
      type: 'object',
      required: ['id'],
      properties: { id: { type: 'number' } },
    },
  },
  {
    name: 'create_company',
    description: 'Create a new company lead with duplicate checking.',
    inputSchema: {
      type: 'object',
      required: ['name', 'officialWebsite'],
      properties: {
        name: { type: 'string' },
        officialWebsite: { type: 'string' },
        contactPerson: { type: 'string' },
        email: { type: 'string' },
        phone: { type: 'string' },
        source: { type: 'string' },
        notes: { type: 'string' },
        status: { type: 'string' },
        nextFollowUpDate: { type: 'string' },
        followUpReason: { type: 'string' },
      },
    },
  },
  {
    name: 'update_company',
    description: 'Update company details (name, website, contactPerson, email, phone, status).',
    inputSchema: {
      type: 'object',
      required: ['id'],
      properties: {
        id: { type: 'number' },
        name: { type: 'string' },
        officialWebsite: { type: 'string' },
        contactPerson: { type: 'string' },
        email: { type: 'string' },
        phone: { type: 'string' },
        status: { type: 'string' },
      },
    },
  },
  {
    name: 'update_company_status',
    description: 'Update a company pipeline status.',
    inputSchema: {
      type: 'object',
      required: ['id', 'status'],
      properties: {
        id: { type: 'number' },
        status: { type: 'string' },
      },
    },
  },
  {
    name: 'list_contacts',
    description: 'List contacts for a company.',
    inputSchema: {
      type: 'object',
      required: ['companyId'],
      properties: { companyId: { type: 'number' } },
    },
  },
  {
    name: 'get_contact',
    description: 'Get a specific contact under a company.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'contactId'],
      properties: { companyId: { type: 'number' }, contactId: { type: 'number' } },
    },
  },
  {
    name: 'create_contact',
    description: 'Add a contact person to a company.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'name'],
      properties: {
        companyId: { type: 'number' },
        name: { type: 'string' },
        role: { type: 'string' },
        email: { type: 'string' },
        phone: { type: 'string' },
        linkedinUrl: { type: 'string' },
      },
    },
  },
  {
    name: 'update_contact',
    description: 'Update an existing contact person.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'contactId', 'personName'],
      properties: {
        companyId: { type: 'number' },
        contactId: { type: 'number' },
        personName: { type: 'string' },
        designation: { type: 'string' },
        email: { type: 'string' },
        phone: { type: 'string' },
        linkedinUrl: { type: 'string' },
      },
    },
  },
  {
    name: 'update_contact_status',
    description: 'Update a contact pipeline status.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'contactId', 'status'],
      properties: {
        companyId: { type: 'number' },
        contactId: { type: 'number' },
        status: { type: 'string' },
      },
    },
  },
  {
    name: 'schedule_followup',
    description: 'Schedule or reschedule a company follow-up (date: YYYY-MM-DD).',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'date', 'reason'],
      properties: {
        companyId: { type: 'number' },
        date: { type: 'string' },
        reason: { type: 'string' },
      },
    },
  },
  {
    name: 'complete_followup',
    description: 'Mark a company follow-up as completed.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'followUpId'],
      properties: {
        companyId: { type: 'number' },
        followUpId: { type: 'number' },
      },
    },
  },
  {
    name: 'log_company_activity',
    description: 'Log a company-level outreach activity (CALL, EMAIL, MEETING, NOTE).',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'type', 'description'],
      properties: {
        companyId: { type: 'number' },
        type: { type: 'string' },
        description: { type: 'string' },
      },
    },
  },
  {
    name: 'log_contact_activity',
    description: 'Log a person-specific outreach activity.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'contactId', 'activityType', 'description'],
      properties: {
        companyId: { type: 'number' },
        contactId: { type: 'number' },
        activityType: { type: 'string' },
        platform: { type: 'string' },
        activityDate: { type: 'string', description: 'YYYY-MM-DD' },
        description: { type: 'string' },
      },
    },
  },
  {
    name: 'get_contact_activities',
    description: 'Read outreach activities for a specific contact person under a company.',
    inputSchema: {
      type: 'object',
      required: ['companyId', 'contactId'],
      properties: {
        companyId: { type: 'number' },
        contactId: { type: 'number' },
      },
    },
  },
];

async function executeTool(name, args = {}) {
  switch (name) {
    case 'get_dashboard_overview':
      return callCrm('GET', '/api/ai/dashboard/overview');
    case 'check_duplicate': {
      const qs = new URLSearchParams({
        name: args.name || '',
        officialWebsite: args.officialWebsite || '',
      });
      if (args.sourceUrl) qs.set('sourceUrl', args.sourceUrl);
      return callCrm('POST', `/api/ai/companies/check-duplicate?${qs.toString()}`);
    }
    case 'search_companies': {
      const qs = new URLSearchParams();
      if (args.search) qs.set('search', args.search);
      if (args.status) qs.set('status', args.status);
      const query = qs.toString();
      return callCrm('GET', `/api/ai/companies/search${query ? '?' + query : ''}`);
    }
    case 'get_company':
      return callCrm('GET', `/api/ai/companies/${args.id}`);
    case 'create_company':
      return callCrm('POST', '/api/ai/companies', args);
    case 'update_company': {
      const { id, ...body } = args;
      return callCrm('PUT', `/api/ai/companies/${id}`, body);
    }
    case 'update_company_status':
      return callCrm('PATCH', `/api/ai/companies/${args.id}/status`, { status: args.status });
    case 'list_contacts':
      return callCrm('GET', `/api/ai/companies/${args.companyId}/contacts`);
    case 'get_contact':
      return callCrm('GET', `/api/ai/companies/${args.companyId}/contacts/${args.contactId}`);
    case 'create_contact': {
      const { companyId, ...body } = args;
      return callCrm('POST', `/api/ai/companies/${companyId}/contacts`, body);
    }
    case 'update_contact': {
      const { companyId, contactId, ...body } = args;
      return callCrm('PUT', `/api/ai/companies/${companyId}/contacts/${contactId}`, body);
    }
    case 'update_contact_status':
      return callCrm('PATCH', `/api/ai/companies/${args.companyId}/contacts/${args.contactId}/status`, { status: args.status });
    case 'schedule_followup':
      return callCrm('POST', `/api/ai/companies/${args.companyId}/follow-ups`, { date: args.date, reason: args.reason });
    case 'complete_followup':
      return callCrm('PATCH', `/api/ai/companies/${args.companyId}/follow-ups/${args.followUpId}/complete`);
    case 'log_company_activity':
      return callCrm('POST', `/api/ai/companies/${args.companyId}/activities`, { type: args.type, description: args.description });
    case 'log_contact_activity': {
      const { companyId, contactId, activityType, platform, activityDate, description } = args;
      return callCrm('POST', `/api/ai/companies/${companyId}/contacts/${contactId}/activities`, {
        activityType,
        platform,
        activityDate,
        description,
      });
    }
    case 'get_contact_activities':
      return callCrm('GET', `/api/ai/companies/${args.companyId}/contacts/${args.contactId}/activities`);
    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}

const rl = readline.createInterface({ input: process.stdin, terminal: false });
rl.on('line', async (line) => {
  if (!line.trim()) return;
  let req;
  try {
    req = JSON.parse(line);
  } catch {
    return;
  }

  const respond = (result) => {
    if (req.id !== undefined) {
      process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id: req.id, result }) + '\n');
    }
  };
  const respondError = (code, message) => {
    if (req.id !== undefined) {
      process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id: req.id, error: { code, message } }) + '\n');
    }
  };

  try {
    if (req.method === 'initialize') {
      respond({
        protocolVersion: '2024-11-05',
        capabilities: { tools: {} },
        serverInfo: { name: 'appzys-crm-mcp', version: '1.0.0' },
      });
    } else if (req.method && req.method.startsWith('notifications/')) {
      // No response required for JSON-RPC notifications
    } else if (req.method === 'ping') {
      respond({});
    } else if (req.method === 'tools/list') {
      respond({ tools: TOOLS });
    } else if (req.method === 'tools/call') {
      const { name, arguments: args } = req.params || {};
      const data = await executeTool(name, args);
      respond({ content: [{ type: 'text', text: JSON.stringify(data, null, 2) }] });
    } else {
      respondError(-32601, `Method not found: ${req.method}`);
    }
  } catch (err) {
    if (req.method === 'tools/call') {
      respond({ content: [{ type: 'text', text: err.message }], isError: true });
    } else {
      respondError(-32603, err.message);
    }
  }
});
