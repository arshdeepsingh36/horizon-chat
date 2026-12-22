import React, { useState, useRef, useEffect, useCallback } from 'react';
import {
  MagnifyingGlass as Search,
  DotsThreeVertical as MoreVertical,
  ChatCircle as ChatIcon,
  Users,
  GearSix,
  Plus,
  Bell,
  Equals,
  SlidersHorizontal,
  ArrowLeft,
  CaretRight,
  Phone,
  Megaphone,
  LockKey,
  Sun,
  HardDrives,
  Question,
  Check,
  Checks as CheckCheck,
  SignOut as LogOut,
  X,
  User,
  CircleNotch as Loader2,
  Image as ImageIcon,
  Camera,
  Shield
} from '@phosphor-icons/react';
import { uploadToR2 } from '../utils/r2Upload';

const PASTEL_ROWS = [
  { bg: '#FDF2F8', badge: '#F9A8D4', dot: '#F472B6' },
  { bg: '#F0FDF4', badge: '#86EFAC', dot: '#4ADE80' },
  { bg: '#FEFCE8', badge: '#FDE047', dot: '#FACC15' }
];

export default function HorizonChatList({
  user,
  chats,
  onSelectChat,
  onLogout,
  apiBaseUrl,
  token,
  onUpdateUser,
  onOpenAdmin
}) {
  const [activeTab, setActiveTab] = useState('chats'); // 'chats' | 'contacts' | 'settings'
  const [chatFilter, setChatFilter] = useState('all'); // 'all' | 'unread' | 'pinned'
  const [contactFilter, setContactFilter] = useState('all'); // 'all' | 'online' | 'favorites'
  const [searchQuery, setSearchQuery] = useState('');
  const [showMenu, setShowMenu] = useState(false);
  const [showNewChatModal, setShowNewChatModal] = useState(false);
  const [showProfileModal, setShowProfileModal] = useState(false);
  const [notificationsEnabled, setNotificationsEnabled] = useState(true);

  // Directory & New Chat state
  const [searchUsername, setSearchUsername] = useState('');
  const [lookupResult, setLookupResult] = useState([]);
  const [directoryUsers, setDirectoryUsers] = useState([]);
  const [loadingDirectory, setLoadingDirectory] = useState(false);
  const [selectedContactIds, setSelectedContactIds] = useState([]);
  const [lookupError, setLookupError] = useState('');
  const [lookingUp, setLookingUp] = useState(false);

  // Profile editing state
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [avatarError, setAvatarError] = useState('');
  const [displayNameInput, setDisplayNameInput] = useState(user.displayName || user.username || '');
  const [bioStatusInput, setBioStatusInput] = useState(user.bioStatus || 'Hey there! I am using Horizon Chat.');
  const [savingProfile, setSavingProfile] = useState(false);
  const [failedAvatars, setFailedAvatars] = useState({});
  const fileInputRef = useRef(null);

  const handleAvatarError = (url) => {
    if (url) {
      setFailedAvatars((prev) => ({ ...prev, [url]: true }));
    }
  };

  // Load directory contacts when opening Contacts tab or New Chat modal
  const fetchDirectoryUsers = useCallback(async (q = '') => {
    if (!token) return;
    setLoadingDirectory(true);
    try {
      const res = await fetch(`${apiBaseUrl}/api/users/search?q=${encodeURIComponent(q)}`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      if (res.ok) {
        const data = await res.json();
        if (Array.isArray(data)) {
          setDirectoryUsers(data);
        }
      }
    } catch (err) {
      console.warn('[DIRECTORY FETCH ERROR]', err);
    } finally {
      setLoadingDirectory(false);
    }
  }, [apiBaseUrl, token]);

  useEffect(() => {
    if (activeTab === 'contacts' || showNewChatModal) {
      fetchDirectoryUsers(activeTab === 'contacts' ? searchQuery.trim() : '');
    }
  }, [activeTab, showNewChatModal, fetchDirectoryUsers]);

  const handleAvatarFileSelect = async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;

    if (!file.type.startsWith('image/')) {
      setAvatarError('Please select a valid image file (JPEG, PNG, WEBP).');
      return;
    }

    setUploadingAvatar(true);
    setAvatarError('');

    try {
      const { publicUrl } = await uploadToR2({
        file,
        uploadType: 'pfp',
        mediaType: 'image',
        apiBaseUrl,
        token
      });

      if (!publicUrl) {
        throw new Error('Upload completed but failed to obtain public URL.');
      }

      const res = await fetch(`${apiBaseUrl}/api/users/profile`, {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`
        },
        body: JSON.stringify({ avatarUrl: publicUrl })
      });

      if (!res.ok) {
        const errData = await res.json().catch(() => ({}));
        throw new Error(errData.error || 'Failed to update profile avatar');
      }

      const data = await res.json();
      if (data?.user) {
        setFailedAvatars((prev) => {
          const copy = { ...prev };
          delete copy[publicUrl];
          return copy;
        });
        if (onUpdateUser) {
          onUpdateUser(data.user);
        }
      }
    } catch (err) {
      console.error('[AVATAR UPLOAD ERROR]', err);
      setAvatarError(err.message || 'Avatar upload failed.');
    } finally {
      setUploadingAvatar(false);
      if (e.target) e.target.value = '';
    }
  };

  const handleSaveProfileDetails = async (e) => {
    e?.preventDefault();
    setSavingProfile(true);
    setAvatarError('');

    try {
      const res = await fetch(`${apiBaseUrl}/api/users/profile`, {
        method: 'PUT',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`
        },
        body: JSON.stringify({
          displayName: displayNameInput.trim(),
          bioStatus: bioStatusInput.trim()
        })
      });

      if (!res.ok) {
        const errData = await res.json().catch(() => ({}));
        throw new Error(errData.error || 'Failed to save profile');
      }

      const data = await res.json();
      if (onUpdateUser && data.user) {
        onUpdateUser(data.user);
      }
      setShowProfileModal(false);
    } catch (err) {
      console.error('[SAVE PROFILE ERROR]', err);
      setAvatarError(err.message || 'Failed to save profile.');
    } finally {
      setSavingProfile(false);
    }
  };

  // Filter existing chats locally
  const filteredChats = chats.filter((c) => {
    const partner = (c.partnerDisplayName || c.partnerUsername || '').toLowerCase();
    const text = (c.lastMessage?.text || '').toLowerCase();
    const q = searchQuery.toLowerCase().trim();
    const matchesQuery = partner.includes(q) || text.includes(q);
    if (!matchesQuery) return false;
    if (chatFilter === 'unread') return (c.unreadCount || 0) > 0;
    if (chatFilter === 'pinned') return Boolean(c.online);
    return true;
  });

  // Filter directory contacts locally
  const filteredContacts = directoryUsers.filter((u) => {
    const q = searchQuery.toLowerCase().trim();
    const matchesQuery =
      !q ||
      (u.username || '').toLowerCase().includes(q) ||
      (u.displayName || u.display_name || '').toLowerCase().includes(q);
    if (!matchesQuery) return false;
    if (contactFilter === 'online') return Boolean(u.online);
    return true;
  });

  const handleLookupUser = async (e) => {
    e?.preventDefault();
    const clean = searchUsername.trim().toLowerCase().replace(/^@/, '');
    setLookupError('');
    setLookupResult([]);

    if (!clean) {
      setLookupError('Enter a username to search.');
      return;
    }

    if (clean === user.username.toLowerCase()) {
      setLookupError('You cannot start a conversation with yourself.');
      return;
    }

    setLookingUp(true);
    try {
      const searchRes = await fetch(`${apiBaseUrl}/api/users/search?q=${encodeURIComponent(clean)}`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      if (searchRes.ok) {
        const users = await searchRes.json();
        if (Array.isArray(users) && users.length > 0) {
          setLookupResult(users);
          return;
        }
      }

      const res = await fetch(`${apiBaseUrl}/api/users/lookup?username=${encodeURIComponent(clean)}`, {
        headers: { Authorization: `Bearer ${token}` }
      });
      const data = await res.json();
      if (!res.ok) {
        setLookupError(data.error || 'User not found in directory.');
        return;
      }
      setLookupResult([data]);
    } catch (err) {
      console.error('[LOOKUP ERROR]', err);
      setLookupError('Network error connecting to directory.');
    } finally {
      setLookingUp(false);
    }
  };

  const handleStartChatWith = (partner) => {
    setShowNewChatModal(false);
    setSearchUsername('');
    setLookupResult([]);
    setSelectedContactIds([]);
    setLookupError('');
    onSelectChat({
      id: partner.id,
      username: partner.username,
      displayName: partner.displayName || partner.display_name || partner.username,
      avatarUrl: partner.avatarUrl || partner.avatar_url || null,
      bioStatus: partner.bioStatus || partner.bio_status || '',
      online: partner.online || false
    });
  };

  const formatTime = (ts) => {
    if (!ts) return '';
    const d = new Date(ts);
    if (isNaN(d.getTime())) return '';
    return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
  };

  const toggleContactSelection = (id) => {
    setSelectedContactIds((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]
    );
  };

  const handleNextNewChat = () => {
    const pool = lookupResult.length > 0 ? lookupResult : directoryUsers;
    const first = pool.find((u) => selectedContactIds.includes(u.id)) || pool[0];
    if (first) {
      handleStartChatWith(first);
    }
  };

  const suggestedList = (
    lookupResult.length > 0
      ? lookupResult
      : directoryUsers.filter((u) => {
          const q = searchUsername.trim().toLowerCase().replace(/^@/, '');
          if (!q) return true;
          return (
            (u.username || '').toLowerCase().includes(q) ||
            (u.displayName || u.display_name || '').toLowerCase().includes(q)
          );
        })
  );

  return (
    <div className="horizon-chat-list-view">
      {/* ======================================================== */}
      {/* TAB 1: CHATS                                             */}
      {/* ======================================================== */}
      {activeTab === 'chats' && (
        <>
          <div className="horizon-toolbar">
            <button
              className="mate-icon-btn"
              onClick={() => setShowMenu(!showMenu)}
              title="Menu"
              aria-label="Open menu"
              id="btnMenu"
            >
              <Equals size={18} />
            </button>

            <span className="horizon-toolbar-title">Chats</span>

            <div className="horizon-toolbar-actions">
              {(user.isAdmin || user.is_admin) && onOpenAdmin && (
                <button
                  className="mate-icon-btn"
                  onClick={onOpenAdmin}
                  title="Admin Dashboard"
                  aria-label="Admin Dashboard"
                  id="btnAdminDashboard"
                >
                  <Shield size={18} />
                </button>
              )}
              <button
                className="mate-icon-btn"
                onClick={() => setShowMenu(!showMenu)}
                title="Notifications & Options"
                aria-label="Notifications and options"
              >
                <Bell size={18} />
                {chats.some((c) => (c.unreadCount || 0) > 0) && (
                  <span
                    style={{
                      position: 'absolute',
                      top: '9px',
                      right: '9px',
                      width: '7px',
                      height: '7px',
                      borderRadius: '50%',
                      backgroundColor: '#EF4444'
                    }}
                  />
                )}
              </button>
            </div>
          </div>

          {/* Overflow Menu Dropdown */}
          {showMenu && (
            <div
              style={{
                position: 'absolute',
                top: '62px',
                left: '16px',
                backgroundColor: '#FFFFFF',
                border: '1px solid var(--color-border)',
                borderRadius: '16px',
                padding: '6px 0',
                width: '200px',
                boxShadow: '0 12px 32px rgba(17, 17, 17, 0.12)',
                zIndex: 100
              }}
            >
              <div style={{ padding: '10px 14px', fontSize: '12px', color: 'var(--color-text-muted)', borderBottom: '1px solid var(--color-border)' }}>
                Signed in as <strong style={{ color: '#111111' }}>@{user.username}</strong>
              </div>
              {(user.isAdmin || user.is_admin) && onOpenAdmin && (
                <button
                  onClick={() => {
                    setShowMenu(false);
                    onOpenAdmin();
                  }}
                  style={{ width: '100%', padding: '10px 14px', background: 'none', border: 'none', color: '#111111', textAlign: 'left', fontSize: '13px', fontWeight: 500, cursor: 'pointer', display: 'flex', alignItems: 'center', gap: '10px' }}
                >
                  <Shield size={16} />
                  <span>Admin Dashboard</span>
                </button>
              )}
              <button
                onClick={() => {
                  setShowMenu(false);
                  setShowProfileModal(true);
                }}
                style={{ width: '100%', padding: '10px 14px', background: 'none', border: 'none', color: '#111111', textAlign: 'left', fontSize: '13px', fontWeight: 500, cursor: 'pointer', display: 'flex', alignItems: 'center', gap: '10px' }}
              >
                <User size={16} />
                <span>Edit Profile</span>
              </button>
              <button
                onClick={() => {
                  setShowMenu(false);
                  setShowNewChatModal(true);
                }}
                style={{ width: '100%', padding: '10px 14px', background: 'none', border: 'none', color: '#111111', textAlign: 'left', fontSize: '13px', fontWeight: 500, cursor: 'pointer', display: 'flex', alignItems: 'center', gap: '10px' }}
              >
                <MessageSquarePlus size={16} />
                <span>New Chat</span>
              </button>
              <button
                onClick={() => {
                  setShowMenu(false);
                  onLogout();
                }}
                style={{ width: '100%', padding: '10px 14px', background: 'none', border: 'none', color: 'var(--color-destructive)', textAlign: 'left', fontSize: '13px', fontWeight: 500, cursor: 'pointer', display: 'flex', alignItems: 'center', gap: '10px', borderTop: '1px solid var(--color-border)' }}
              >
                <LogOut size={16} />
                <span>Log Out</span>
              </button>
            </div>
          )}

          {/* Pill Search Bar */}
          <div className="mate-search-pill">
            <Search size={18} color="var(--color-text-muted)" />
            <input
              type="text"
              placeholder="Search..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => setSearchQuery('')}
                aria-label="Clear search"
                style={{ background: 'none', border: 'none', color: 'var(--color-text-muted)', cursor: 'pointer', display: 'flex' }}
              >
                <X size={16} />
              </button>
            )}
          </div>

          {/* Horizontal Filter Pills */}
          <div className="mate-filter-row">
            <div className="mate-filter-pills">
              <button
                type="button"
                className={`mate-pill ${chatFilter === 'all' ? 'active' : ''}`}
                onClick={() => setChatFilter('all')}
              >
                All
              </button>
              <button
                type="button"
                className={`mate-pill ${chatFilter === 'unread' ? 'active' : ''}`}
                onClick={() => setChatFilter('unread')}
              >
                Unread
              </button>
              <button
                type="button"
                className={`mate-pill ${chatFilter === 'pinned' ? 'active' : ''}`}
                onClick={() => setChatFilter('pinned')}
              >
                Online
              </button>
            </div>
            <button
              type="button"
              className="mate-icon-btn"
              style={{ width: '36px', height: '36px', borderRadius: '10px' }}
              onClick={() => setChatFilter(chatFilter === 'all' ? 'unread' : 'all')}
              title="Toggle filter"
              aria-label="Toggle filter"
            >
              <SlidersHorizontal size={16} />
            </button>
          </div>

          {/* Chats List */}
          <div className="horizon-chat-recycler">
            {filteredChats.length === 0 ? (
              <div style={{ padding: '48px 24px', textAlign: 'center', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '12px' }}>
                <div style={{ width: '56px', height: '56px', borderRadius: '18px', backgroundColor: 'var(--color-surface-elevated)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#111111' }}>
                  <ChatIcon size={26} />
                </div>
                <div style={{ fontSize: '15px', fontWeight: 600, color: '#111111' }}>
                  {searchQuery ? 'No matching chats' : 'No conversations yet'}
                </div>
                <div style={{ fontSize: '13px', color: 'var(--color-text-muted)', maxWidth: '240px', lineHeight: 1.4 }}>
                  Tap the + button below to find someone and start chatting.
                </div>
              </div>
            ) : (
              filteredChats.map((chat, idx) => {
                const isUnread = (chat.unreadCount || 0) > 0;
                const pastel = PASTEL_ROWS[idx % PASTEL_ROWS.length];
                const lastText = chat.lastMessage?.text || (chat.lastMessage?.attachmentType && chat.lastMessage.attachmentType !== 'NONE' ? chat.lastMessage.attachmentType : 'Start a conversation');
                const isOutgoing = chat.lastMessage && Number(chat.lastMessage.senderId) === Number(user.id);
                const avatarSrc = chat.partnerAvatarUrl || chat.partner_avatar_url;

                return (
                  <div
                    key={chat.partnerId}
                    className="horizon-chat-cell"
                    style={{
                      backgroundColor: isUnread ? pastel.bg : undefined
                    }}
                    onClick={() =>
                      onSelectChat({
                        id: chat.partnerId,
                        username: chat.partnerUsername,
                        displayName: chat.partnerDisplayName || chat.partnerUsername,
                        avatarUrl: avatarSrc || null,
                        bioStatus: chat.partnerBioStatus || '',
                        online: chat.online || false
                      })
                    }
                  >
                    <div className={`horizon-cell-avatar ${chat.online ? 'online' : ''}`}>
                      {avatarSrc && !failedAvatars[avatarSrc] ? (
                        <img
                          src={avatarSrc}
                          alt={chat.partnerUsername}
                          className="horizon-avatar-img"
                          onError={() => handleAvatarError(avatarSrc)}
                        />
                      ) : (
                        (chat.partnerUsername || 'U').slice(0, 2).toUpperCase()
                      )}
                    </div>

                    <div className="horizon-cell-content">
                      <div className="horizon-cell-top">
                        <span className="horizon-cell-username">
                          {chat.partnerDisplayName || chat.partnerUsername}
                        </span>
                        <span className="horizon-cell-time">
                          {formatTime(chat.lastMessage?.createdAt)}
                        </span>
                      </div>

                      <div className="horizon-cell-bottom">
                        <div style={{ display: 'flex', alignItems: 'center', gap: '4px', minWidth: 0, flex: 1 }}>
                          {chat.lastMessage?.attachmentType === 'IMAGE' && (
                            <ImageIcon size={13} color="var(--color-text-muted)" />
                          )}
                          <span className="horizon-cell-snippet" style={{ color: isUnread ? '#111111' : 'var(--color-text-muted)', fontWeight: isUnread ? 500 : 400 }}>
                            {lastText}
                          </span>
                        </div>

                        {isUnread ? (
                          <span
                            style={{
                              minWidth: '20px',
                              height: '20px',
                              padding: '0 6px',
                              borderRadius: '999px',
                              backgroundColor: pastel.badge,
                              color: '#111111',
                              fontSize: '11px',
                              fontWeight: 700,
                              display: 'inline-flex',
                              alignItems: 'center',
                              justifyContent: 'center',
                              flexShrink: 0
                            }}
                          >
                            {chat.unreadCount}
                          </span>
                        ) : (
                          isOutgoing && (
                            <span style={{ color: chat.lastMessage?.status === 'READ' ? '#111111' : 'var(--color-text-muted)', display: 'inline-flex' }}>
                              {chat.lastMessage?.status === 'SENT' ? <Check size={15} /> : <CheckCheck size={15} />}
                            </span>
                          )
                        )}
                      </div>
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </>
      )}

      {/* ======================================================== */}
      {/* TAB 2: CONTACTS DIRECTORY                                */}
      {/* ======================================================== */}
      {activeTab === 'contacts' && (
        <>
          <div className="horizon-toolbar">
            <button
              className="mate-icon-btn"
              onClick={() => setActiveTab('chats')}
              title="Back to Chats"
              aria-label="Back to Chats"
            >
              <Equals size={18} />
            </button>

            <span className="horizon-toolbar-title">Contacts</span>

            <button
              className="mate-icon-btn"
              onClick={() => setShowNewChatModal(true)}
              title="Add Contact / New Chat"
              aria-label="New Chat"
            >
              <Plus size={18} />
            </button>
          </div>

          <div className="mate-search-pill">
            <Search size={18} color="var(--color-text-muted)" />
            <input
              type="text"
              placeholder="Search contacts..."
              value={searchQuery}
              onChange={(e) => {
                setSearchQuery(e.target.value);
                fetchDirectoryUsers(e.target.value.trim());
              }}
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => {
                  setSearchQuery('');
                  fetchDirectoryUsers('');
                }}
                aria-label="Clear search"
                style={{ background: 'none', border: 'none', color: 'var(--color-text-muted)', cursor: 'pointer', display: 'flex' }}
              >
                <X size={16} />
              </button>
            )}
          </div>

          <div className="mate-filter-row">
            <div className="mate-filter-pills">
              <button
                type="button"
                className={`mate-pill ${contactFilter === 'all' ? 'active' : ''}`}
                onClick={() => setContactFilter('all')}
              >
                All
              </button>
              <button
                type="button"
                className={`mate-pill ${contactFilter === 'online' ? 'active' : ''}`}
                onClick={() => setContactFilter('online')}
              >
                <span style={{ width: '7px', height: '7px', borderRadius: '50%', backgroundColor: 'var(--color-online-dot)' }} />
                Online
              </button>
              <button
                type="button"
                className={`mate-pill ${contactFilter === 'favorites' ? 'active' : ''}`}
                onClick={() => setContactFilter('favorites')}
              >
                Favorites
              </button>
            </div>
            <button
              type="button"
              className="mate-icon-btn"
              style={{ width: '36px', height: '36px', borderRadius: '10px' }}
              onClick={() => fetchDirectoryUsers(searchQuery.trim())}
              title="Refresh directory"
              aria-label="Refresh directory"
            >
              <SlidersHorizontal size={16} />
            </button>
          </div>

          <div className="horizon-chat-recycler">
            {loadingDirectory ? (
              <div style={{ padding: '40px', display: 'flex', justifyContent: 'center', color: 'var(--color-text-muted)' }}>
                <Loader2 size={22} style={{ animation: 'spin 1s linear infinite' }} />
              </div>
            ) : filteredContacts.length === 0 ? (
              <div style={{ padding: '40px 24px', textAlign: 'center', color: 'var(--color-text-muted)', fontSize: '14px' }}>
                No contacts found.
              </div>
            ) : (
              filteredContacts.map((contact) => {
                const avatarSrc = contact.avatarUrl || contact.avatar_url;
                return (
                  <div key={contact.id} className="horizon-chat-cell" onClick={() => handleStartChatWith(contact)}>
                    <div className={`horizon-cell-avatar ${contact.online ? 'online' : ''}`}>
                      {avatarSrc && !failedAvatars[avatarSrc] ? (
                        <img
                          src={avatarSrc}
                          alt={contact.username}
                          className="horizon-avatar-img"
                          onError={() => handleAvatarError(avatarSrc)}
                        />
                      ) : (
                        (contact.username || 'U').slice(0, 2).toUpperCase()
                      )}
                    </div>

                    <div className="horizon-cell-content">
                      <span className="horizon-cell-username">
                        {contact.displayName || contact.display_name || contact.username}
                      </span>
                      <span className="horizon-cell-snippet">@{contact.username}</span>
                    </div>

                    <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                      <button
                        type="button"
                        className="mate-icon-btn"
                        style={{ width: '36px', height: '36px', borderRadius: '10px' }}
                        onClick={(e) => {
                          e.stopPropagation();
                          handleStartChatWith(contact);
                        }}
                        title="Message"
                        aria-label={`Message ${contact.username}`}
                      >
                        <ChatIcon size={17} />
                      </button>
                      <button
                        type="button"
                        className="mate-icon-btn"
                        style={{ width: '36px', height: '36px', borderRadius: '10px' }}
                        onClick={(e) => {
                          e.stopPropagation();
                          handleStartChatWith(contact);
                        }}
                        title="Voice Call"
                        aria-label={`Call ${contact.username}`}
                      >
                        <Phone size={17} />
                      </button>
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </>
      )}

      {/* ======================================================== */}
      {/* TAB 3: SETTINGS & PROFILE                                */}
      {/* ======================================================== */}
      {activeTab === 'settings' && (
        <>
          <div className="horizon-toolbar">
            <button
              className="mate-icon-btn"
              onClick={() => setActiveTab('chats')}
              title="Back"
              aria-label="Back to Chats"
            >
              <ArrowLeft size={18} />
            </button>

            <span className="horizon-toolbar-title">Settings</span>

            <button
              className="mate-icon-btn"
              onClick={() => {
                if ((user.isAdmin || user.is_admin) && onOpenAdmin) {
                  onOpenAdmin();
                } else {
                  setShowProfileModal(true);
                }
              }}
              title={(user.isAdmin || user.is_admin) ? 'Admin Dashboard' : 'Edit Profile'}
              aria-label="Preferences"
            >
              <SlidersHorizontal size={18} />
            </button>
          </div>

          <div className="horizon-chat-recycler" style={{ padding: '8px 16px 96px 16px', gap: '16px' }}>
            {/* Profile Card */}
            <div
              style={{
                backgroundColor: '#FFFFFF',
                border: '1px solid var(--color-border)',
                borderRadius: '18px',
                padding: '16px',
                display: 'flex',
                alignItems: 'center',
                gap: '16px'
              }}
            >
              <div className="horizon-cell-avatar" style={{ width: '64px', height: '64px', fontSize: '20px' }}>
                {user.avatarUrl && !failedAvatars[user.avatarUrl] ? (
                  <img
                    src={user.avatarUrl}
                    alt={user.username}
                    className="horizon-avatar-img"
                    onError={() => handleAvatarError(user.avatarUrl)}
                  />
                ) : (
                  (user.displayName || user.username || 'U').slice(0, 2).toUpperCase()
                )}
              </div>

              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ fontSize: '18px', fontWeight: 700, color: '#111111' }}>
                  {user.displayName || user.username}
                </div>
                <div style={{ fontSize: '13px', color: 'var(--color-text-muted)', marginBottom: '8px' }}>
                  @{user.username}
                </div>
                <button
                  type="button"
                  onClick={() => setShowProfileModal(true)}
                  style={{
                    backgroundColor: 'var(--pastel-mint)',
                    color: '#111111',
                    border: 'none',
                    borderRadius: '999px',
                    padding: '5px 14px',
                    fontSize: '12px',
                    fontWeight: 600,
                    cursor: 'pointer'
                  }}
                >
                  Edit Profile
                </button>
              </div>
            </div>

            {/* Grouped Settings Card */}
            <div
              style={{
                backgroundColor: '#F9FAFB',
                border: '1px solid var(--color-border)',
                borderRadius: '18px',
                overflow: 'hidden'
              }}
            >
              {[
                {
                  icon: <LockKey size={19} />,
                  label: 'Account & Privacy',
                  onClick: () => setShowProfileModal(true)
                },
                {
                  icon: <Bell size={19} />,
                  label: 'Notifications',
                  toggle: true
                },
                {
                  icon: <Sun size={19} />,
                  label: 'Appearance',
                  value: 'Light',
                  onClick: () => {}
                },
                {
                  icon: <ImageIcon size={19} />,
                  label: 'Chat Wallpaper',
                  onClick: () => {}
                },
                {
                  icon: <HardDrives size={19} />,
                  label: 'Storage & Data',
                  onClick: () => {}
                },
                {
                  icon: <Question size={19} />,
                  label: 'Help & Support',
                  onClick: () => {}
                },
                ...((user.isAdmin || user.is_admin) && onOpenAdmin
                  ? [{ icon: <Shield size={19} />, label: 'Admin Dashboard', onClick: onOpenAdmin }]
                  : [])
              ].map((item, idx, arr) => (
                <div
                  key={item.label}
                  onClick={item.toggle ? () => setNotificationsEnabled(!notificationsEnabled) : item.onClick}
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    padding: '14px 16px',
                    cursor: 'pointer',
                    borderBottom: idx < arr.length - 1 ? '1px solid var(--color-border)' : 'none'
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '12px', color: '#111111', fontSize: '14px', fontWeight: 500 }}>
                    {item.icon}
                    <span>{item.label}</span>
                  </div>
                  {item.toggle ? (
                    <div
                      style={{
                        width: '44px',
                        height: '24px',
                        borderRadius: '999px',
                        backgroundColor: notificationsEnabled ? '#86EFAC' : '#D4D4D8',
                        padding: '2px',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: notificationsEnabled ? 'flex-end' : 'flex-start',
                        transition: 'all 0.2s ease'
                      }}
                    >
                      <div style={{ width: '20px', height: '20px', borderRadius: '50%', backgroundColor: '#FFFFFF', boxShadow: '0 1px 3px rgba(0,0,0,0.2)' }} />
                    </div>
                  ) : (
                    <div style={{ display: 'flex', alignItems: 'center', gap: '6px', color: 'var(--color-text-muted)', fontSize: '13px' }}>
                      {item.value && <span>{item.value}</span>}
                      <CaretRight size={16} />
                    </div>
                  )}
                </div>
              ))}
            </div>

            {/* Separated Log Out Row */}
            <button
              type="button"
              onClick={onLogout}
              style={{
                width: '100%',
                backgroundColor: '#F9FAFB',
                border: '1px solid var(--color-border)',
                borderRadius: '16px',
                padding: '14px 16px',
                color: 'var(--color-destructive)',
                fontSize: '14px',
                fontWeight: 600,
                textAlign: 'left',
                cursor: 'pointer',
                display: 'flex',
                alignItems: 'center',
                gap: '10px'
              }}
            >
              <LogOut size={18} />
              <span>Log Out</span>
            </button>
          </div>
        </>
      )}

      {/* ======================================================== */}
      {/* FLOATING BOTTOM PILL NAV + DETACHED '+' BUTTON           */}
      {/* ======================================================== */}
      <div className="mate-bottom-nav-wrap">
        <div className="mate-bottom-pill">
          <button
            type="button"
            className={`mate-nav-btn ${activeTab === 'chats' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('chats');
              setSearchQuery('');
            }}
            title="Chats"
            aria-label="Chats"
          >
            <ChatIcon size={20} weight={activeTab === 'chats' ? 'fill' : 'regular'} />
          </button>
          <button
            type="button"
            className={`mate-nav-btn ${activeTab === 'contacts' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('contacts');
              setSearchQuery('');
            }}
            title="Contacts"
            aria-label="Contacts"
          >
            <Users size={20} weight={activeTab === 'contacts' ? 'fill' : 'regular'} />
          </button>
          <button
            type="button"
            className={`mate-nav-btn ${activeTab === 'settings' ? 'active' : ''}`}
            onClick={() => setActiveTab('settings')}
            title="Settings"
            aria-label="Settings"
          >
            <GearSix size={20} weight={activeTab === 'settings' ? 'fill' : 'regular'} />
          </button>
        </div>

        <button
          type="button"
          className="mate-bottom-fab"
          onClick={() => setShowNewChatModal(true)}
          title="New Chat"
          aria-label="New Chat"
          id="fabNewChat"
        >
          <Plus size={22} />
        </button>
      </div>

      {/* ======================================================== */}
      {/* NEW CHAT / GROUP PICKER MODAL                            */}
      {/* ======================================================== */}
      {showNewChatModal && (
        <div className="horizon-modal-overlay" style={{ backgroundColor: 'rgba(17, 17, 17, 0.35)', backdropFilter: 'blur(4px)' }}>
          <div
            className="horizon-modal-card"
            style={{
              backgroundColor: '#FFFFFF',
              border: '1px solid var(--color-border)',
              borderRadius: '24px',
              maxWidth: '400px',
              maxHeight: '85vh',
              display: 'flex',
              flexDirection: 'column',
              overflow: 'hidden'
            }}
          >
            <div className="horizon-toolbar" style={{ padding: '12px 16px' }}>
              <button
                type="button"
                className="mate-icon-btn"
                onClick={() => {
                  setShowNewChatModal(false);
                  setSearchUsername('');
                  setLookupResult([]);
                  setSelectedContactIds([]);
                  setLookupError('');
                }}
                aria-label="Close New Chat"
              >
                <X size={18} />
              </button>

              <span className="horizon-toolbar-title">New Chat</span>

              <button
                type="button"
                onClick={handleNextNewChat}
                disabled={suggestedList.length === 0}
                style={{
                  backgroundColor: '#111111',
                  color: '#FFFFFF',
                  border: 'none',
                  borderRadius: '999px',
                  padding: '8px 18px',
                  fontSize: '13px',
                  fontWeight: 600,
                  cursor: 'pointer',
                  opacity: suggestedList.length === 0 ? 0.4 : 1
                }}
              >
                Next
              </button>
            </div>

            <form onSubmit={handleLookupUser} className="mate-search-pill" style={{ marginTop: 0 }}>
              <Search size={18} color="var(--color-text-muted)" />
              <input
                id="etSearchUsername"
                type="text"
                placeholder="Search people..."
                value={searchUsername}
                onChange={(e) => setSearchUsername(e.target.value.toLowerCase().replace(/[^a-z0-9_]/g, ''))}
                autoFocus
              />
              {lookingUp && <Loader2 size={16} style={{ animation: 'spin 1s linear infinite' }} />}
            </form>

            {lookupError && (
              <div className="horizon-error-banner" style={{ margin: '0 16px 8px 16px' }}>
                {lookupError}
              </div>
            )}

            <div style={{ padding: '0 16px 12px 16px', display: 'flex', flexDirection: 'column', gap: '8px' }}>
              <div
                onClick={() => handleNextNewChat()}
                style={{
                  backgroundColor: '#F9FAFB',
                  borderRadius: '14px',
                  padding: '10px 12px',
                  display: 'flex',
                  alignItems: 'center',
                  gap: '12px',
                  cursor: 'pointer'
                }}
              >
                <div style={{ width: '36px', height: '36px', borderRadius: '10px', backgroundColor: 'var(--pastel-pink)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#111111' }}>
                  <Users size={18} weight="fill" />
                </div>
                <span style={{ fontSize: '14px', fontWeight: 600, color: '#111111' }}>New Group</span>
              </div>

              <div
                onClick={() => handleNextNewChat()}
                style={{
                  backgroundColor: '#F9FAFB',
                  borderRadius: '14px',
                  padding: '10px 12px',
                  display: 'flex',
                  alignItems: 'center',
                  gap: '12px',
                  cursor: 'pointer'
                }}
              >
                <div style={{ width: '36px', height: '36px', borderRadius: '10px', backgroundColor: 'var(--pastel-mint)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#111111' }}>
                  <Megaphone size={18} weight="fill" />
                </div>
                <span style={{ fontSize: '14px', fontWeight: 600, color: '#111111' }}>New Broadcast</span>
              </div>
            </div>

            <div style={{ padding: '4px 16px 8px 16px', fontSize: '13px', fontWeight: 600, color: 'var(--color-text-muted)' }}>
              Suggested
            </div>

            <div style={{ flex: 1, overflowY: 'auto', padding: '0 12px 16px 12px', display: 'flex', flexDirection: 'column', gap: '4px' }}>
              {suggestedList.length === 0 ? (
                <div style={{ padding: '20px', textAlign: 'center', fontSize: '13px', color: 'var(--color-text-muted)' }}>
                  Type a username and press Enter to search directory.
                </div>
              ) : (
                suggestedList.map((foundUser) => {
                  const isSelected = selectedContactIds.includes(foundUser.id);
                  const avatarSrc = foundUser.avatar_url || foundUser.avatarUrl;
                  return (
                    <div
                      key={foundUser.id}
                      onClick={() => handleStartChatWith(foundUser)}
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: '12px',
                        padding: '8px 10px',
                        borderRadius: '14px',
                        cursor: 'pointer'
                      }}
                    >
                      <div className={`horizon-cell-avatar ${foundUser.online ? 'online' : ''}`} style={{ width: '42px', height: '42px', fontSize: '14px' }}>
                        {avatarSrc && !failedAvatars[avatarSrc] ? (
                          <img
                            src={avatarSrc}
                            alt={foundUser.username}
                            className="horizon-avatar-img"
                            onError={() => handleAvatarError(avatarSrc)}
                          />
                        ) : (
                          foundUser.username.slice(0, 2).toUpperCase()
                        )}
                      </div>

                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div style={{ fontWeight: 600, fontSize: '14px', color: '#111111' }}>
                          {foundUser.displayName || foundUser.display_name || foundUser.username}
                        </div>
                        <div style={{ fontSize: '12px', color: 'var(--color-text-muted)', whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                          {foundUser.bioStatus || foundUser.bio_status || `@${foundUser.username}`}
                        </div>
                      </div>

                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          toggleContactSelection(foundUser.id);
                        }}
                        aria-label={`Select ${foundUser.username}`}
                        style={{
                          width: '22px',
                          height: '22px',
                          borderRadius: '6px',
                          border: isSelected ? 'none' : '1.5px solid #D4D4D8',
                          backgroundColor: isSelected ? '#111111' : '#FFFFFF',
                          color: '#FFFFFF',
                          display: 'flex',
                          alignItems: 'center',
                          justifyContent: 'center',
                          cursor: 'pointer'
                        }}
                      >
                        {isSelected && <Check size={13} weight="bold" />}
                      </button>
                    </div>
                  );
                })
              )}
            </div>
          </div>
        </div>
      )}

      {/* Hidden File Input for Avatar Upload */}
      <input
        type="file"
        ref={fileInputRef}
        onChange={handleAvatarFileSelect}
        accept="image/jpeg,image/png,image/webp"
        style={{ display: 'none' }}
      />

      {/* User Profile & Avatar Settings Modal */}
      {showProfileModal && (
        <div className="horizon-modal-overlay" style={{ backgroundColor: 'rgba(17, 17, 17, 0.35)', backdropFilter: 'blur(4px)' }}>
          <div className="horizon-modal-card" style={{ maxWidth: '380px', backgroundColor: '#FFFFFF', border: '1px solid var(--color-border)', borderRadius: '24px' }}>
            <div className="horizon-modal-header" style={{ borderBottom: '1px solid var(--color-border)' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                <User size={18} color="#111111" />
                <h3 className="horizon-modal-title" style={{ color: '#111111' }}>Edit Profile</h3>
              </div>
              <button
                className="mate-icon-btn"
                style={{ width: '32px', height: '32px', borderRadius: '10px' }}
                onClick={() => setShowProfileModal(false)}
                title="Close"
                aria-label="Close"
              >
                <X size={16} />
              </button>
            </div>

            <div style={{ padding: '20px', display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '16px' }}>
              <div style={{ position: 'relative' }}>
                <div
                  className="horizon-cell-avatar"
                  style={{
                    width: '88px',
                    height: '88px',
                    fontSize: '28px',
                    border: '2px solid var(--color-border)'
                  }}
                >
                  {user.avatarUrl && !failedAvatars[user.avatarUrl] ? (
                    <img
                      src={user.avatarUrl}
                      alt={user.username}
                      className="horizon-avatar-img"
                      onError={() => handleAvatarError(user.avatarUrl)}
                    />
                  ) : (
                    (displayNameInput || user.username || 'U').slice(0, 2).toUpperCase()
                  )}
                </div>

                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  disabled={uploadingAvatar}
                  style={{
                    position: 'absolute',
                    bottom: '0',
                    right: '0',
                    width: '30px',
                    height: '30px',
                    borderRadius: '50%',
                    backgroundColor: '#111111',
                    border: '2px solid #FFFFFF',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    cursor: 'pointer',
                    color: '#FFFFFF'
                  }}
                  title="Upload New Avatar"
                  aria-label="Upload New Avatar"
                >
                  {uploadingAvatar ? (
                    <Loader2 size={15} style={{ animation: 'spin 1s linear infinite' }} />
                  ) : (
                    <Camera size={15} />
                  )}
                </button>
              </div>

              {uploadingAvatar && (
                <div style={{ fontSize: '12px', color: 'var(--color-text-muted)', display: 'flex', alignItems: 'center', gap: '6px' }}>
                  <Loader2 size={14} style={{ animation: 'spin 1s linear infinite' }} />
                  <span>Uploading avatar...</span>
                </div>
              )}

              {avatarError && (
                <div style={{ fontSize: '12px', color: '#DC2626', textAlign: 'center' }}>
                  {avatarError}
                </div>
              )}

              <form onSubmit={handleSaveProfileDetails} style={{ width: '100%', display: 'flex', flexDirection: 'column', gap: '12px' }}>
                <div>
                  <label style={{ fontSize: '11px', color: 'var(--color-text-muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Username
                  </label>
                  <input
                    type="text"
                    value={`@${user.username}`}
                    disabled
                    style={{
                      width: '100%',
                      padding: '10px 12px',
                      backgroundColor: 'var(--color-surface-elevated)',
                      border: '1px solid var(--color-border)',
                      borderRadius: '10px',
                      color: 'var(--color-text-muted)',
                      fontSize: '13px',
                      marginTop: '4px'
                    }}
                  />
                </div>

                <div>
                  <label style={{ fontSize: '11px', color: 'var(--color-text-muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Display Name
                  </label>
                  <input
                    type="text"
                    value={displayNameInput}
                    onChange={(e) => setDisplayNameInput(e.target.value)}
                    placeholder="Enter display name"
                    style={{
                      width: '100%',
                      padding: '10px 12px',
                      backgroundColor: '#FFFFFF',
                      border: '1px solid var(--color-border)',
                      borderRadius: '10px',
                      color: '#111111',
                      fontSize: '13px',
                      marginTop: '4px'
                    }}
                  />
                </div>

                <div>
                  <label style={{ fontSize: '11px', color: 'var(--color-text-muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Bio / Status
                  </label>
                  <input
                    type="text"
                    value={bioStatusInput}
                    onChange={(e) => setBioStatusInput(e.target.value)}
                    placeholder="Hey there! I am using Horizon Chat."
                    style={{
                      width: '100%',
                      padding: '10px 12px',
                      backgroundColor: '#FFFFFF',
                      border: '1px solid var(--color-border)',
                      borderRadius: '10px',
                      color: '#111111',
                      fontSize: '13px',
                      marginTop: '4px'
                    }}
                  />
                </div>

                <div style={{ display: 'flex', gap: '10px', marginTop: '8px' }}>
                  <button
                    type="button"
                    onClick={() => setShowProfileModal(false)}
                    style={{
                      flex: 1,
                      padding: '10px',
                      backgroundColor: '#FFFFFF',
                      border: '1px solid var(--color-border)',
                      borderRadius: '12px',
                      color: '#111111',
                      fontSize: '13px',
                      fontWeight: 600,
                      cursor: 'pointer'
                    }}
                  >
                    Cancel
                  </button>
                  <button
                    type="submit"
                    disabled={savingProfile}
                    className="horizon-btn-primary"
                    style={{ flex: 1, height: '40px', fontSize: '13px', borderRadius: '12px' }}
                  >
                    {savingProfile ? (
                      <Loader2 size={15} style={{ animation: 'spin 1s linear infinite' }} />
                    ) : (
                      'Save Details'
                    )}
                  </button>
                </div>
              </form>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
