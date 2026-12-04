import React, { useState, useCallback } from 'react';
import { Link } from 'react-router-dom';
import {
  ShieldCheck,
  Lock,
  Users,
  Activity,
  Bot,
  KeyRound,
  Copy,
  Check,
  AlertTriangle,
  RefreshCw,
  UserX,
  UserCheck,
  ArrowLeft,
  Eye,
  EyeOff,
  Loader2,
  Calendar,
  UserPlus,
  Monitor,
  Trash2,
} from 'lucide-react';
import { ADMIN_API, getBackendOrigin } from '../services/api';

export default function AdminPortalPage() {
  // Admin token is intentionally kept in React memory ONLY (never localStorage)
  // so every browser/tab open requires re-entering the Admin password.
  const [adminToken, setAdminToken] = useState('');
  const [adminPasswordInput, setAdminPasswordInput] = useState('');
  const [showAdminPass, setShowAdminPass] = useState(false);
  const [authError, setAuthError] = useState('');
  const [authLoading, setAuthLoading] = useState(false);

  const [activeTab, setActiveTab] = useState('members'); // 'members' | 'activity' | 'ai' | 'security'
  const [isLoading, setIsLoading] = useState(false);
  const [statusMessage, setStatusMessage] = useState('');
  const [errorMessage, setErrorMessage] = useState('');

  // Members state
  const [employees, setEmployees] = useState([]);
  const [sharedUsername, setSharedUsername] = useState('appzys');
  const [passwordDrafts, setPasswordDrafts] = useState({});
  const [editingPasswordFor, setEditingPasswordFor] = useState({});
  const [nameDrafts, setNameDrafts] = useState({});
  const [confirmDeactivateMember, setConfirmDeactivateMember] = useState(null);
  const [confirmDeleteMember, setConfirmDeleteMember] = useState(null);
  const [confirmRemoveDevice, setConfirmRemoveDevice] = useState(null);
  const [showAddMember, setShowAddMember] = useState(false);
  const [newMemberName, setNewMemberName] = useState('');
  const [newMemberPassword, setNewMemberPassword] = useState('');

  // Daily activity state
  const todayIso = new Date().toISOString().slice(0, 10);
  const [activityDate, setActivityDate] = useState(todayIso);
  const [activityMemberFilter, setActivityMemberFilter] = useState('');
  const [dailyActivities, setDailyActivities] = useState([]);

  // Shared AI Key state
  const [sharedAiKey, setSharedAiKey] = useState('');
  const [sharedAiKeyDraft, setSharedAiKeyDraft] = useState('');
  const [copiedText, setCopiedText] = useState('');

  // Change Admin Password state
  const [currentAdminPass, setCurrentAdminPass] = useState('');
  const [newAdminPass, setNewAdminPass] = useState('');
  const [confirmAdminPass, setConfirmAdminPass] = useState('');

  const backendOrigin = getBackendOrigin();

  const clearAlerts = () => {
    setStatusMessage('');
    setErrorMessage('');
  };

  const loadAllAdminData = useCallback(async (token, date = activityDate, memberId = activityMemberFilter) => {
    setIsLoading(true);
    try {
      const [empList, activityRes, aiRes] = await Promise.all([
        ADMIN_API.listEmployees(token),
        ADMIN_API.getDailyActivities(token, date, memberId),
        ADMIN_API.getSharedAiKey(token),
      ]);
      setEmployees(empList || []);
      if (empList && empList.length > 0 && empList[0].sharedUsername) {
        setSharedUsername(empList[0].sharedUsername);
      }
      const names = {};
      (empList || []).forEach((e) => {
        names[e.memberId] = e.memberName;
      });
      setNameDrafts(names);
      setDailyActivities(activityRes?.activities || []);
      setSharedAiKey(aiRes?.sharedAiKey || '');
      setSharedAiKeyDraft(aiRes?.sharedAiKey || '');
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to load admin data.');
    } finally {
      setIsLoading(false);
    }
  }, [activityDate, activityMemberFilter]);

  const handleAdminLogin = async (e) => {
    e.preventDefault();
    setAuthError('');
    if (!adminPasswordInput) {
      setAuthError('Please enter the Admin password.');
      return;
    }
    setAuthLoading(true);
    try {
      const res = await ADMIN_API.login(adminPasswordInput);
      if (res?.authenticated && res?.token) {
        setAdminToken(res.token);
        if (res.sharedUsername) setSharedUsername(res.sharedUsername);
        setAdminPasswordInput('');
        await loadAllAdminData(res.token);
      } else {
        setAuthError(res?.message || 'Invalid Admin password.');
      }
    } catch (err) {
      setAuthError(err.response?.data?.message || err.message || 'Invalid Admin password.');
    } finally {
      setAuthLoading(false);
    }
  };

  const handleAdminLock = () => {
    setAdminToken('');
    setEmployees([]);
    setDailyActivities([]);
    setSharedAiKey('');
    clearAlerts();
  };

  const handleSetMemberPassword = async (memberId) => {
    clearAlerts();
    const pass = (passwordDrafts[memberId] || '').trim();
    if (pass.length < 4) {
      setErrorMessage('Password must be at least 4 characters.');
      return;
    }
    try {
      await ADMIN_API.setEmployeePassword(adminToken, memberId, pass);
      setPasswordDrafts((prev) => ({ ...prev, [memberId]: '' }));
      setEditingPasswordFor((prev) => ({ ...prev, [memberId]: false }));
      setStatusMessage(`Unique password updated for ${memberId}.`);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to update member password.');
    }
  };

  const handleUpdateMemberName = async (memberId) => {
    clearAlerts();
    const name = (nameDrafts[memberId] || '').trim();
    if (!name) {
      setErrorMessage('Member name cannot be empty.');
      return;
    }
    try {
      await ADMIN_API.updateEmployeeName(adminToken, memberId, name);
      setStatusMessage(`Updated display name for ${memberId}.`);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to update member name.');
    }
  };

  const handleConfirmDeactivate = async () => {
    if (!confirmDeactivateMember) return;
    clearAlerts();
    try {
      const res = await ADMIN_API.revokeEmployee(adminToken, confirmDeactivateMember.memberId);
      setStatusMessage(res?.message || `${confirmDeactivateMember.memberName} deactivated and logged out.`);
      setConfirmDeactivateMember(null);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to deactivate member.');
      setConfirmDeactivateMember(null);
    }
  };

  const handleActivateMember = async (memberId) => {
    clearAlerts();
    try {
      const res = await ADMIN_API.restoreEmployee(adminToken, memberId);
      setStatusMessage(res?.message || `${memberId} activated.`);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to activate member.');
    }
  };

  const handleAddMember = async (e) => {
    e.preventDefault();
    clearAlerts();
    try {
      const res = await ADMIN_API.createEmployee(adminToken, newMemberName.trim(), newMemberPassword.trim());
      setStatusMessage(res?.message || 'New member added.');
      setNewMemberName('');
      setNewMemberPassword('');
      setShowAddMember(false);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to add member.');
    }
  };

  const handleConfirmRemoveDevice = async () => {
    if (!confirmRemoveDevice) return;
    clearAlerts();
    try {
      await ADMIN_API.revokeSingleSession(adminToken, confirmRemoveDevice.sessionId);
      setStatusMessage(`Removed "${confirmRemoveDevice.deviceName}" from ${confirmRemoveDevice.memberName}.`);
      setConfirmRemoveDevice(null);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to remove device.');
      setConfirmRemoveDevice(null);
    }
  };

  const handleConfirmDeleteMember = async () => {
    if (!confirmDeleteMember) return;
    clearAlerts();
    try {
      const res = await ADMIN_API.deleteEmployee(adminToken, confirmDeleteMember.memberId);
      setStatusMessage(res?.message || `Deleted ${confirmDeleteMember.memberName}.`);
      setConfirmDeleteMember(null);
      await loadAllAdminData(adminToken);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to delete member.');
      setConfirmDeleteMember(null);
    }
  };

  const handleRefreshActivities = async (newDate = activityDate, newMember = activityMemberFilter) => {
    clearAlerts();
    setActivityDate(newDate);
    setActivityMemberFilter(newMember);
    setIsLoading(true);
    try {
      const res = await ADMIN_API.getDailyActivities(adminToken, newDate, newMember);
      setDailyActivities(res?.activities || []);
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to fetch daily activities.');
    } finally {
      setIsLoading(false);
    }
  };

  const handleUpdateSharedAiKey = async (e) => {
    e.preventDefault();
    clearAlerts();
    try {
      const res = await ADMIN_API.updateSharedAiKey(adminToken, sharedAiKeyDraft);
      setSharedAiKey(res.sharedAiKey);
      setStatusMessage('Shared AI Key updated successfully.');
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to update Shared AI Key.');
    }
  };

  const handleChangeAdminPassword = async (e) => {
    e.preventDefault();
    clearAlerts();
    if (newAdminPass !== confirmAdminPass) {
      setErrorMessage('New admin password and confirmation do not match.');
      return;
    }
    try {
      await ADMIN_API.changePassword(adminToken, currentAdminPass, newAdminPass);
      setCurrentAdminPass('');
      setNewAdminPass('');
      setConfirmAdminPass('');
      alert('Admin password updated successfully. Please log in with your new password.');
      handleAdminLock();
    } catch (err) {
      setErrorMessage(err.response?.data?.message || err.message || 'Failed to change admin password.');
    }
  };

  const handleCopy = (label, value) => {
    navigator.clipboard.writeText(value);
    setCopiedText(label);
    setTimeout(() => setCopiedText(''), 2000);
  };

  // =========================================================================
  // ADMIN PASSWORD GATE (Session-only, asked every time)
  // =========================================================================
  if (!adminToken) {
    return (
      <div className="min-h-screen bg-[#0F0C20] flex items-center justify-center p-4">
        <div className="w-full max-w-md bg-white rounded-3xl shadow-2xl overflow-hidden border border-gray-100">
          <div className="bg-gradient-to-br from-[#1E1B4B] via-[#2E1065] to-[#4C1D95] p-6 text-white text-center">
            <div className="w-12 h-12 rounded-2xl bg-white/10 flex items-center justify-center mx-auto mb-3 border border-white/20">
              <ShieldCheck className="w-6 h-6 text-emerald-300" />
            </div>
            <h1 className="text-xl font-bold">APPZYS CRM Admin Portal</h1>
            <p className="text-xs text-purple-200 mt-1">
              Session-only access • Password required every visit
            </p>
          </div>

          <form onSubmit={handleAdminLogin} className="p-6 space-y-4">
            {authError && (
              <div className="p-3 rounded-xl bg-red-50 border border-red-200 text-red-700 text-xs font-medium">
                {authError}
              </div>
            )}

            <div className="space-y-1.5">
              <label className="block text-xs font-semibold text-gray-700">Admin Password</label>
              <div className="relative">
                <Lock className="w-4 h-4 text-gray-400 absolute left-3.5 top-1/2 -translate-y-1/2" />
                <input
                  type={showAdminPass ? 'text' : 'password'}
                  value={adminPasswordInput}
                  onChange={(e) => setAdminPasswordInput(e.target.value)}
                  placeholder="Enter admin password"
                  autoFocus
                  className="w-full pl-10 pr-10 py-2.5 text-sm bg-gray-50 border border-gray-200 rounded-xl focus:outline-none focus:ring-2 focus:ring-crm-primary/20 focus:border-crm-primary"
                />
                <button
                  type="button"
                  onClick={() => setShowAdminPass(!showAdminPass)}
                  className="absolute right-3 top-1/2 -translate-y-1/2 text-gray-400 hover:text-gray-600 p-1"
                >
                  {showAdminPass ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                </button>
              </div>
            </div>

            <button
              type="submit"
              disabled={authLoading}
              className="w-full py-3 rounded-xl bg-crm-primary hover:bg-crm-primary-hover text-white font-bold text-sm flex items-center justify-center gap-2 cursor-pointer disabled:opacity-60"
            >
              {authLoading ? <Loader2 className="w-4 h-4 animate-spin" /> : <Lock className="w-4 h-4" />}
              <span>Unlock Admin Portal</span>
            </button>

            <div className="text-center pt-1">
              <Link to="/" className="inline-flex items-center gap-1 text-xs text-gray-500 hover:text-crm-primary">
                <ArrowLeft className="w-3.5 h-3.5" /> Back to Team CRM
              </Link>
            </div>
          </form>
        </div>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-gray-50 text-gray-900">
      {/* Top Bar */}
      <header className="bg-white border-b border-gray-200 sticky top-0 z-20">
        <div className="max-w-6xl mx-auto px-4 sm:px-6 py-3.5 flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-9 h-9 rounded-xl bg-crm-primary text-white flex items-center justify-center">
              <ShieldCheck className="w-5 h-5" />
            </div>
            <div>
              <h1 className="text-base font-bold text-gray-900">APPZYS CRM Admin</h1>
              <p className="text-xs text-gray-500">
                Shared Username: <span className="font-mono font-semibold text-gray-800">{sharedUsername}</span>
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              onClick={() => loadAllAdminData(adminToken)}
              disabled={isLoading}
              className="px-3 py-1.5 rounded-lg border border-gray-200 text-xs font-medium text-gray-700 hover:bg-gray-50 flex items-center gap-1.5 cursor-pointer"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              Refresh
            </button>
            <Link
              to="/"
              className="px-3 py-1.5 rounded-lg border border-gray-200 text-xs font-medium text-gray-700 hover:bg-gray-50"
            >
              CRM App
            </Link>
            <button
              onClick={handleAdminLock}
              className="px-3 py-1.5 rounded-lg bg-gray-900 text-white text-xs font-semibold hover:bg-gray-800 flex items-center gap-1.5 cursor-pointer"
            >
              <Lock className="w-3.5 h-3.5" />
              Lock Admin
            </button>
          </div>
        </div>

        {/* Navigation Tabs */}
        <div className="max-w-6xl mx-auto px-4 sm:px-6 flex gap-1 overflow-x-auto">
          {[
            { id: 'members', label: 'Team Members & Passwords', icon: Users },
            { id: 'activity', label: 'Daily Activity', icon: Activity },
            { id: 'ai', label: 'AI Key & Endpoints', icon: Bot },
            { id: 'security', label: 'Change Admin Password', icon: KeyRound },
          ].map((tab) => {
            const Icon = tab.icon;
            const active = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => {
                  clearAlerts();
                  setActiveTab(tab.id);
                }}
                className={`px-4 py-2.5 text-xs font-semibold border-b-2 flex items-center gap-1.5 whitespace-nowrap cursor-pointer transition-colors ${
                  active
                    ? 'border-crm-primary text-crm-primary'
                    : 'border-transparent text-gray-500 hover:text-gray-800'
                }`}
              >
                <Icon className="w-4 h-4" />
                {tab.label}
              </button>
            );
          })}
        </div>
      </header>

      <main className="max-w-6xl mx-auto px-4 sm:px-6 py-6 space-y-5">
        {statusMessage && (
          <div className="p-3.5 rounded-xl bg-emerald-50 border border-emerald-200 text-emerald-800 text-xs font-medium">
            {statusMessage}
          </div>
        )}
        {errorMessage && (
          <div className="p-3.5 rounded-xl bg-red-50 border border-red-200 text-red-700 text-xs font-medium">
            {errorMessage}
          </div>
        )}

        {/* TAB 1: TEAM MEMBERS & UNIQUE PASSWORDS */}
        {activeTab === 'members' && (
          <div className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-sm font-bold text-gray-900">Team Members ({employees.length})</h2>
                <p className="text-xs text-gray-500">
                  Add new members, set unique passwords, and view or remove logged-in browsers/devices.
                </p>
              </div>
              <button
                onClick={() => setShowAddMember(!showAddMember)}
                className="px-4 py-2 rounded-xl bg-crm-primary hover:bg-crm-primary-hover text-white text-xs font-bold flex items-center gap-1.5 cursor-pointer"
              >
                <UserPlus className="w-4 h-4" />
                Add Member
              </button>
            </div>

            {showAddMember && (
              <form
                onSubmit={handleAddMember}
                className="bg-white rounded-2xl border border-purple-200 p-4 flex flex-wrap items-end gap-3 shadow-sm"
              >
                <div className="flex-1 min-w-[180px]">
                  <label className="block text-xs font-semibold text-gray-700 mb-1">Member Name</label>
                  <input
                    type="text"
                    value={newMemberName}
                    onChange={(e) => setNewMemberName(e.target.value)}
                    placeholder="e.g. Karthik"
                    required
                    className="w-full text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2"
                  />
                </div>
                <div className="flex-1 min-w-[200px]">
                  <label className="block text-xs font-semibold text-gray-700 mb-1">
                    Unique Password (min 4 chars)
                  </label>
                  <input
                    type="text"
                    value={newMemberPassword}
                    onChange={(e) => setNewMemberPassword(e.target.value)}
                    placeholder="Enter unique password"
                    required
                    minLength={4}
                    className="w-full text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2"
                  />
                </div>
                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={() => setShowAddMember(false)}
                    className="px-3.5 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-600 hover:bg-gray-50 cursor-pointer"
                  >
                    Cancel
                  </button>
                  <button
                    type="submit"
                    className="px-4 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-bold cursor-pointer"
                  >
                    Create Member
                  </button>
                </div>
              </form>
            )}

            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {employees.map((emp) => {
                const isActive = emp.status === 'ACTIVE';
                const devices = emp.devices || [];
                return (
                  <div
                    key={emp.memberId}
                    className={`bg-white rounded-2xl border p-5 space-y-4 shadow-sm ${
                      isActive ? 'border-gray-200' : 'border-red-200 bg-red-50/30'
                    }`}
                  >
                  <div className="flex items-start justify-between gap-3">
                    <div className="flex-1 space-y-2">
                      <div className="flex items-center justify-between gap-2">
                        <div className="flex items-center gap-2 flex-wrap">
                          <span className="text-[11px] font-mono px-2 py-0.5 rounded bg-gray-100 text-gray-600">
                            {emp.memberId}
                          </span>
                          <span
                            className={`text-[11px] font-semibold px-2 py-0.5 rounded-full ${
                              isActive
                                ? 'bg-emerald-100 text-emerald-700'
                                : 'bg-red-100 text-red-700'
                            }`}
                          >
                            {isActive ? 'ACTIVE' : 'DEACTIVATED'}
                          </span>
                          <span
                            className={`text-[11px] px-2 py-0.5 rounded-full ${
                              emp.hasPassword
                                ? 'bg-purple-100 text-purple-700'
                                : 'bg-amber-100 text-amber-800'
                            }`}
                          >
                            {emp.hasPassword ? 'Password Set' : 'No Password'}
                          </span>
                        </div>

                        <button
                          type="button"
                          onClick={() => setConfirmDeleteMember(emp)}
                          className="p-1.5 rounded-lg text-gray-400 hover:text-red-600 hover:bg-red-50 transition-colors cursor-pointer shrink-0"
                          title={`Delete ${emp.memberName}`}
                        >
                          <Trash2 className="w-4 h-4" />
                        </button>
                      </div>

                      <div className="flex items-center gap-2">
                        <input
                          type="text"
                          value={nameDrafts[emp.memberId] ?? emp.memberName}
                          onChange={(e) =>
                            setNameDrafts((prev) => ({ ...prev, [emp.memberId]: e.target.value }))
                          }
                          className="text-sm font-bold text-gray-900 bg-gray-50 border border-gray-200 rounded-lg px-2.5 py-1 flex-1"
                        />
                        <button
                          onClick={() => handleUpdateMemberName(emp.memberId)}
                          className="px-2.5 py-1 text-xs font-semibold rounded-lg border border-gray-200 hover:bg-gray-100 cursor-pointer"
                        >
                          Save Name
                        </button>
                      </div>
                      <p className="text-[11px] text-gray-500">
                        Active saved browsers: <strong>{emp.activeDeviceCount || 0}</strong>
                      </p>
                    </div>
                  </div>

                  {/* Unique Password Assignment */}
                  <div className="pt-2 border-t border-gray-100 space-y-2">
                    {emp.hasPassword && !editingPasswordFor[emp.memberId] ? (
                      <div className="flex items-center justify-between gap-2">
                        <span className="text-xs text-gray-500">
                          Password configured for <span className="font-mono font-semibold text-gray-700">{sharedUsername}</span>
                        </span>
                        <button
                          type="button"
                          onClick={() =>
                            setEditingPasswordFor((prev) => ({ ...prev, [emp.memberId]: true }))
                          }
                          className="px-3 py-1.5 rounded-xl border border-purple-200 bg-purple-50 hover:bg-purple-100 text-crm-primary text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
                        >
                          <KeyRound className="w-3.5 h-3.5" />
                          Change Password
                        </button>
                      </div>
                    ) : (
                      <>
                        <label className="block text-xs font-semibold text-gray-700">
                          {emp.hasPassword ? 'New Unique Password' : 'Set Unique Password'} (for username{' '}
                          <span className="font-mono">{sharedUsername}</span>)
                        </label>
                        <div className="flex gap-2">
                          <input
                            type="text"
                            value={passwordDrafts[emp.memberId] || ''}
                            onChange={(e) =>
                              setPasswordDrafts((prev) => ({ ...prev, [emp.memberId]: e.target.value }))
                            }
                            placeholder="Enter unique password (min 4 chars)"
                            className="flex-1 text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2 focus:outline-none focus:ring-2 focus:ring-crm-primary/20"
                          />
                          <button
                            type="button"
                            onClick={() => handleSetMemberPassword(emp.memberId)}
                            className="px-3.5 py-2 rounded-xl bg-crm-primary hover:bg-crm-primary-hover text-white text-xs font-semibold cursor-pointer"
                          >
                            Save Password
                          </button>
                          {emp.hasPassword && (
                            <button
                              type="button"
                              onClick={() => {
                                setEditingPasswordFor((prev) => ({ ...prev, [emp.memberId]: false }));
                                setPasswordDrafts((prev) => ({ ...prev, [emp.memberId]: '' }));
                              }}
                              className="px-3 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-600 hover:bg-gray-50 cursor-pointer"
                            >
                              Cancel
                            </button>
                          )}
                        </div>
                      </>
                    )}
                  </div>

                  {/* Logged-in Devices & Browsers */}
                  <div className="pt-2 border-t border-gray-100 space-y-2">
                    <div className="flex items-center justify-between">
                      <span className="text-xs font-semibold text-gray-700 flex items-center gap-1.5">
                        <Monitor className="w-3.5 h-3.5 text-gray-500" />
                        Logged-in Devices & Browsers ({devices.length})
                      </span>
                    </div>
                    {devices.length === 0 ? (
                      <p className="text-[11px] text-gray-400">No active browsers logged in.</p>
                    ) : (
                      <div className="space-y-1.5 max-h-36 overflow-y-auto pr-1">
                        {devices.map((dev) => (
                          <div
                            key={dev.sessionId}
                            className="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg bg-gray-50 border border-gray-200 text-xs"
                          >
                            <div className="min-w-0">
                              <div className="font-semibold text-gray-800 truncate">{dev.deviceName}</div>
                              <div className="text-[10px] text-gray-400">
                                Last active: {dev.lastActiveAt ? new Date(dev.lastActiveAt).toLocaleString() : '-'}
                              </div>
                            </div>
                            <button
                              type="button"
                              onClick={() =>
                                setConfirmRemoveDevice({
                                  sessionId: dev.sessionId,
                                  deviceName: dev.deviceName,
                                  memberName: emp.memberName,
                                })
                              }
                              className="p-1.5 rounded-lg text-red-600 hover:bg-red-100 cursor-pointer shrink-0"
                              title="Remove this device/browser"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>

                  {/* Activate / Deactivate with Double-Check Confirmation */}
                  <div className="pt-2 border-t border-gray-100 flex justify-end">
                    {isActive ? (
                      <button
                        onClick={() => setConfirmDeactivateMember(emp)}
                        className="px-3.5 py-2 rounded-xl bg-red-50 hover:bg-red-100 text-red-700 border border-red-200 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
                      >
                        <UserX className="w-3.5 h-3.5" />
                        Deactivate Member
                      </button>
                    ) : (
                      <button
                        onClick={() => handleActivateMember(emp.memberId)}
                        className="px-3.5 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
                      >
                        <UserCheck className="w-3.5 h-3.5" />
                        Activate Member
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
            </div>
          </div>
        )}

        {/* TAB 2: DAILY ACTIVITY */}
        {activeTab === 'activity' && (
          <div className="bg-white rounded-2xl border border-gray-200 p-5 space-y-4 shadow-sm">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-sm font-bold text-gray-900">Daily Member Activity</h2>
                <p className="text-xs text-gray-500">Track who created or updated leads/contacts each day.</p>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <div className="flex items-center gap-1.5 bg-gray-50 border border-gray-200 rounded-xl px-3 py-1.5">
                  <Calendar className="w-3.5 h-3.5 text-gray-500" />
                  <input
                    type="date"
                    value={activityDate}
                    onChange={(e) => handleRefreshActivities(e.target.value, activityMemberFilter)}
                    className="text-xs bg-transparent focus:outline-none"
                  />
                </div>
                <select
                  value={activityMemberFilter}
                  onChange={(e) => handleRefreshActivities(activityDate, e.target.value)}
                  className="text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-1.5"
                >
                  <option value="">All Members</option>
                  {employees.map((e) => (
                    <option key={e.memberId} value={e.memberId}>
                      {e.memberName} ({e.memberId})
                    </option>
                  ))}
                  <option value="ai-shared">AI Assistant (ai-shared)</option>
                </select>
              </div>
            </div>

            {dailyActivities.length === 0 ? (
              <div className="text-center py-10 text-xs text-gray-500">
                No activities recorded for {activityDate}.
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead>
                    <tr className="border-b border-gray-200 text-gray-500">
                      <th className="py-2 pr-3 font-semibold">Time</th>
                      <th className="py-2 pr-3 font-semibold">Member</th>
                      <th className="py-2 pr-3 font-semibold">Action</th>
                      <th className="py-2 pr-3 font-semibold">Company</th>
                      <th className="py-2 font-semibold">Details</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-gray-100">
                    {dailyActivities.map((act) => (
                      <tr key={act.id} className="hover:bg-gray-50">
                        <td className="py-2.5 pr-3 text-gray-500 whitespace-nowrap">
                          {act.eventTimestamp ? new Date(act.eventTimestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '-'}
                        </td>
                        <td className="py-2.5 pr-3 font-semibold text-gray-900 whitespace-nowrap">
                          {act.memberName}
                        </td>
                        <td className="py-2.5 pr-3">
                          <span className="px-2 py-0.5 rounded bg-purple-50 text-purple-700 font-medium">
                            {act.activityType}
                          </span>
                        </td>
                        <td className="py-2.5 pr-3 font-medium text-gray-800">
                          {act.companyName || '-'}
                        </td>
                        <td className="py-2.5 text-gray-600">{act.description || act.title}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}

        {/* TAB 3: SHARED AI KEY & ENDPOINTS */}
        {activeTab === 'ai' && (
          <div className="bg-white rounded-2xl border border-gray-200 p-5 space-y-5 shadow-sm">
            <div>
              <h2 className="text-sm font-bold text-gray-900">Shared AI Integration (Any AI Client)</h2>
              <p className="text-xs text-gray-500 mt-0.5">
                Use this Render URL + API Key in ChatGPT Custom GPT, Claude, Gemini, or Antigravity to perform CRM CRUD (no DELETE access).
              </p>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <div className="p-3.5 rounded-xl bg-gray-50 border border-gray-200 space-y-1">
                <span className="text-[11px] font-semibold text-gray-500 uppercase">Backend Base URL</span>
                <div className="flex items-center justify-between gap-2">
                  <code className="text-xs font-mono text-gray-900 break-all">{backendOrigin}</code>
                  <button
                    onClick={() => handleCopy('url', backendOrigin)}
                    className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600 cursor-pointer shrink-0"
                  >
                    {copiedText === 'url' ? <Check className="w-3.5 h-3.5 text-emerald-600" /> : <Copy className="w-3.5 h-3.5" />}
                  </button>
                </div>
              </div>

              <div className="p-3.5 rounded-xl bg-gray-50 border border-gray-200 space-y-1">
                <span className="text-[11px] font-semibold text-gray-500 uppercase">Current Shared AI Key</span>
                <div className="flex items-center justify-between gap-2">
                  <code className="text-xs font-mono text-gray-900 break-all">{sharedAiKey}</code>
                  <button
                    onClick={() => handleCopy('aikey', sharedAiKey)}
                    className="p-1.5 rounded-lg hover:bg-gray-200 text-gray-600 cursor-pointer shrink-0"
                  >
                    {copiedText === 'aikey' ? <Check className="w-3.5 h-3.5 text-emerald-600" /> : <Copy className="w-3.5 h-3.5" />}
                  </button>
                </div>
              </div>
            </div>

            <form onSubmit={handleUpdateSharedAiKey} className="pt-2 border-t border-gray-100 space-y-2">
              <label className="block text-xs font-semibold text-gray-700">
                Change Shared AI Key (Header: <code className="font-mono">Authorization: Bearer &lt;KEY&gt;</code>)
              </label>
              <div className="flex gap-2">
                <input
                  type="text"
                  value={sharedAiKeyDraft}
                  onChange={(e) => setSharedAiKeyDraft(e.target.value)}
                  placeholder="Enter new shared AI key (min 8 chars)"
                  className="flex-1 text-xs font-mono bg-gray-50 border border-gray-200 rounded-xl px-3 py-2"
                />
                <button
                  type="submit"
                  className="px-4 py-2 rounded-xl bg-crm-primary hover:bg-crm-primary-hover text-white text-xs font-semibold cursor-pointer"
                >
                  Update AI Key
                </button>
              </div>
            </form>
          </div>
        )}

        {/* TAB 4: CHANGE ADMIN PASSWORD */}
        {activeTab === 'security' && (
          <div className="max-w-md bg-white rounded-2xl border border-gray-200 p-5 space-y-4 shadow-sm">
            <div>
              <h2 className="text-sm font-bold text-gray-900">Change Admin Password</h2>
              <p className="text-xs text-gray-500 mt-0.5">
                Stored securely in the database. Changing it will immediately log out all open Admin sessions.
              </p>
            </div>

            <form onSubmit={handleChangeAdminPassword} className="space-y-3">
              <div>
                <label className="block text-xs font-semibold text-gray-700 mb-1">Current Admin Password</label>
                <input
                  type="password"
                  value={currentAdminPass}
                  onChange={(e) => setCurrentAdminPass(e.target.value)}
                  required
                  className="w-full text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2.5"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-gray-700 mb-1">New Admin Password</label>
                <input
                  type="password"
                  value={newAdminPass}
                  onChange={(e) => setNewAdminPass(e.target.value)}
                  required
                  minLength={4}
                  className="w-full text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2.5"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-gray-700 mb-1">Confirm New Admin Password</label>
                <input
                  type="password"
                  value={confirmAdminPass}
                  onChange={(e) => setConfirmAdminPass(e.target.value)}
                  required
                  minLength={4}
                  className="w-full text-xs bg-gray-50 border border-gray-200 rounded-xl px-3 py-2.5"
                />
              </div>
              <button
                type="submit"
                className="w-full py-2.5 rounded-xl bg-crm-primary hover:bg-crm-primary-hover text-white text-xs font-bold cursor-pointer"
              >
                Update Admin Password
              </button>
            </form>
          </div>
        )}
      </main>

      {/* EXTRA CONFIRMATION MODAL FOR MEMBER DEACTIVATION */}
      {confirmDeactivateMember && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-sm">
          <div className="w-full max-w-md bg-white rounded-2xl shadow-2xl border border-red-200 p-6 space-y-4">
            <div className="flex items-start gap-3">
              <div className="w-10 h-10 rounded-full bg-red-100 text-red-600 flex items-center justify-center shrink-0">
                <AlertTriangle className="w-5 h-5" />
              </div>
              <div>
                <h3 className="text-base font-bold text-gray-900">Confirm Member Deactivation</h3>
                <p className="text-xs text-gray-600 mt-1 leading-relaxed">
                  Are you sure you want to deactivate{' '}
                  <strong className="text-gray-900">{confirmDeactivateMember.memberName}</strong> ({confirmDeactivateMember.memberId})?
                </p>
                <p className="text-xs text-red-700 font-medium mt-2">
                  Their password will be blocked and all permanently saved browsers on their devices will be logged out immediately.
                </p>
              </div>
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setConfirmDeactivateMember(null)}
                className="px-4 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-700 hover:bg-gray-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleConfirmDeactivate}
                className="px-4 py-2 rounded-xl bg-red-600 hover:bg-red-700 text-white text-xs font-bold cursor-pointer"
              >
                Yes, Confirm Deactivate
              </button>
            </div>
          </div>
        </div>
      )}
      {/* EXTRA CONFIRMATION MODAL FOR SINGLE DEVICE/BROWSER REMOVAL */}
      {confirmRemoveDevice && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-sm">
          <div className="w-full max-w-md bg-white rounded-2xl shadow-2xl border border-red-200 p-6 space-y-4">
            <div className="flex items-start gap-3">
              <div className="w-10 h-10 rounded-full bg-red-100 text-red-600 flex items-center justify-center shrink-0">
                <Trash2 className="w-5 h-5" />
              </div>
              <div>
                <h3 className="text-base font-bold text-gray-900">Remove Device / Browser</h3>
                <p className="text-xs text-gray-600 mt-1 leading-relaxed">
                  Are you sure you want to remove <strong className="text-gray-900">{confirmRemoveDevice.deviceName}</strong> for{' '}
                  <strong className="text-gray-900">{confirmRemoveDevice.memberName}</strong>?
                </p>
                <p className="text-xs text-red-700 font-medium mt-2">
                  Only this browser/device will be logged out immediately. Their other devices will stay active.
                </p>
              </div>
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setConfirmRemoveDevice(null)}
                className="px-4 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-700 hover:bg-gray-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleConfirmRemoveDevice}
                className="px-4 py-2 rounded-xl bg-red-600 hover:bg-red-700 text-white text-xs font-bold cursor-pointer"
              >
                Yes, Remove Device
              </button>
            </div>
          </div>
        </div>
      )}
      {/* EXTRA CONFIRMATION MODAL FOR MEMBER DELETION */}
      {confirmDeleteMember && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-sm">
          <div className="w-full max-w-md bg-white rounded-2xl shadow-2xl border border-red-200 p-6 space-y-4">
            <div className="flex items-start gap-3">
              <div className="w-10 h-10 rounded-full bg-red-100 text-red-600 flex items-center justify-center shrink-0">
                <Trash2 className="w-5 h-5" />
              </div>
              <div>
                <h3 className="text-base font-bold text-gray-900">Delete Member Permanently</h3>
                <p className="text-xs text-gray-600 mt-1 leading-relaxed">
                  Are you sure you want to permanently delete{' '}
                  <strong className="text-gray-900">{confirmDeleteMember.memberName}</strong> ({confirmDeleteMember.memberId})?
                </p>
                <p className="text-xs text-red-700 font-medium mt-2">
                  This member card, their password, and all their saved browser sessions will be permanently removed.
                </p>
              </div>
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setConfirmDeleteMember(null)}
                className="px-4 py-2 rounded-xl border border-gray-200 text-xs font-semibold text-gray-700 hover:bg-gray-50 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={handleConfirmDeleteMember}
                className="px-4 py-2 rounded-xl bg-red-600 hover:bg-red-700 text-white text-xs font-bold cursor-pointer"
              >
                Yes, Delete Member
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
