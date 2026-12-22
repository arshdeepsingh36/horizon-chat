import React, { useState, useEffect, useRef } from 'react';
import {
  ArrowBendUpLeft,
  Smiley,
  PencilSimple,
  Trash,
  Paperclip as PhPaperclip,
  PaperPlaneTilt,
  Microphone,
  Image as PhImage,
  FilmStrip,
  FileText as PhFileText,
  Eye as PhEye,
  Plus as PhPlus,
  Phone as PhPhone,
  VideoCamera as PhVideoCamera,
  ArrowLeft,
  Paperclip,
  PaperPlaneTilt as Send,
  Check,
  Checks as CheckCheck,
  DownloadSimple as Download,
  CircleNotch as Loader2,
  Image as ImageIcon,
  Clock,
  Play,
  Pause,
  Microphone as Mic,
  FileText,
  FilmStrip as Film,
  ArrowSquareOut as ExternalLink,
  ArrowBendUpLeft as Share2,
  X,
  Eye,
  Trash as Trash2,
  Broadcast as Radio,
  Smiley as Smile,
  MagnifyingGlassPlus as ZoomIn,
  MagnifyingGlassMinus as ZoomOut,
  ArrowCounterClockwise as RotateCcw
} from '@phosphor-icons/react';
import { uploadToR2, sanitizeMediaUrl } from '../utils/r2Upload';

const REACTION_EMOJIS = ['👍', '❤️', '😂', '😮', '😢', '🙏'];

// Helper to normalize message objects across snake_case and camelCase
function normalizeMsg(m) {
  if (!m) return null;
  const id = Number(m.id) || m.id;
  const tempId = m.tempId || m.localClientId || m.clientSideId || null;
  const senderId = Number(m.senderId ?? m.sender_id);
  const recipientId = Number(m.recipientId ?? m.recipient_id);
  const text = m.text ?? m.message_text ?? m.messageText ?? '';
  const attachmentType = m.attachmentType ?? m.attachment_type ?? 'NONE';
  const rawAttachmentUrl = m.attachmentUrl ?? m.attachment_url ?? m.mediaUrl ?? m.media_url ?? null;
  const attachmentUrl = rawAttachmentUrl ? sanitizeMediaUrl(rawAttachmentUrl) : null;
  const r2Key = m.r2Key ?? m.r2_key ?? null;
  const thumbnailBlur = m.thumbnailBlur ?? m.thumbnail_blur ?? null;
  const fileSizeBytes = Number(m.fileSizeBytes ?? m.file_size_bytes ?? 0);
  const status = m.status || 'SENT';
  const isViewOnce = Boolean(m.isViewOnce ?? m.is_view_once);
  const isViewed = Boolean(m.isViewed ?? m.is_viewed);
  const isPinned = Boolean(m.isPinned ?? m.is_pinned);
  const deletedForEveryone = Boolean(m.deletedForEveryone ?? m.deleted_for_everyone);
  const deletedByUsers = m.deletedByUsers ?? (typeof m.deleted_by_users === 'string' ? JSON.parse(m.deleted_by_users || '[]') : (m.deleted_by_users || []));
  const replyToId = m.replyToId ? Number(m.replyToId) : (m.reply_to_id ? Number(m.reply_to_id) : null);
  const reactions = m.reactions ? (typeof m.reactions === 'string' ? JSON.parse(m.reactions) : m.reactions) : {};
  const readAt = m.readAt ?? m.read_at ?? null;
  const createdAt = m.createdAt ?? m.created_at ?? new Date().toISOString();
  const pending = Boolean(m.pending);

  const displayText = deletedForEveryone ? 'This message was deleted' : text;
  const displayAttachmentType = deletedForEveryone ? 'NONE' : attachmentType;
  const displayAttachmentUrl = deletedForEveryone ? null : attachmentUrl;

  return {
    id,
    tempId,
    senderId,
    recipientId,
    text: displayText,
    attachmentType: displayAttachmentType,
    attachmentUrl: displayAttachmentUrl,
    r2Key: deletedForEveryone ? null : r2Key,
    thumbnailBlur: deletedForEveryone ? null : thumbnailBlur,
    fileSizeBytes: deletedForEveryone ? 0 : fileSizeBytes,
    status,
    isViewOnce,
    isViewed,
    isPinned,
    isEdited: Boolean(m.isEdited ?? m.is_edited),
    deletedForEveryone,
    deletedByUsers,
    replyToId,
    reactions,
    readAt,
    createdAt,
    pending
  };
}

// Global deduplication helper by unique message_id and tempId
function deduplicateMessages(msgList) {
  const seenIds = new Set();
  const seenTemps = new Set();
  const result = [];
  for (const m of msgList) {
    if (!m) continue;
    if (m.id && seenIds.has(m.id)) continue;
    if (m.tempId && seenTemps.has(m.tempId)) continue;
    if (m.id) seenIds.add(m.id);
    if (m.tempId) seenTemps.add(m.tempId);
    result.push(m);
  }
  return result;
}

export default function HorizonChatView({
  user,
  partner, // { id, username, online }
  socket,
  apiBaseUrl,
  token,
  onBack,
  onMessageSent
}) {
  const [messages, setMessages] = useState([]);
  const [inputText, setInputText] = useState('');
  const [loadingInitial, setLoadingInitial] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [hasMoreOlder, setHasMoreOlder] = useState(true);
  const [downloadedMedia, setDownloadedMedia] = useState({}); // { [messageId]: boolean }
  const [downloadingMedia, setDownloadingMedia] = useState({}); // { [messageId]: boolean }
  const [isPartnerOnline, setIsPartnerOnline] = useState(partner?.online || false);
  const [playingVoiceId, setPlayingVoiceId] = useState(null);
  const [voiceProgress, setVoiceProgress] = useState(0);
  const [lightboxMedia, setLightboxMedia] = useState(null); // { type: 'IMAGE'|'VIDEO', url, title, sender, timestamp, caption }
  const [zoomScale, setZoomScale] = useState(1);
  const [zoomPan, setZoomPan] = useState({ x: 0, y: 0 });
  const [isPanning, setIsPanning] = useState(false);
  const [panStart, setPanStart] = useState({ x: 0, y: 0 });
  const [showProfileModal, setShowProfileModal] = useState(false);
  const [activeProfileTab, setActiveProfileTab] = useState('media'); // 'media' | 'docs' | 'links'
  const [failedImages, setFailedImages] = useState({});

  // Quoted Reply & Reaction states
  const [replyingToMessage, setReplyingToMessage] = useState(null);
  const [editingMessage, setEditingMessage] = useState(null);
  const [highlightedMsgId, setHighlightedMsgId] = useState(null);
  const [activeReactionMenuId, setActiveReactionMenuId] = useState(null);
  const holdTimerRef = useRef(null);

  const startHoldReaction = (msg) => {
    if (msg.deletedForEveryone) return;
    if (holdTimerRef.current) clearTimeout(holdTimerRef.current);
    holdTimerRef.current = setTimeout(() => {
      if (navigator.vibrate) navigator.vibrate(25);
      setActiveReactionMenuId(msg.id);
      holdTimerRef.current = null;
    }, 420);
  };

  const cancelHoldReaction = () => {
    if (holdTimerRef.current) {
      clearTimeout(holdTimerRef.current);
      holdTimerRef.current = null;
    }
  };

  const handleImageError = (urlOrKey) => {
    if (urlOrKey) {
      setFailedImages((prev) => ({ ...prev, [urlOrKey]: true }));
    }
  };

  const [isRecordingVoice, setIsRecordingVoice] = useState(false);
  const [recordingDuration, setRecordingDuration] = useState(0);
  const [isViewOnceSelected, setIsViewOnceSelected] = useState(false);
  const [showAttachMenu, setShowAttachMenu] = useState(false);
  const [uploadingMedia, setUploadingMedia] = useState(false);
  const [activeMessageMenuId, setActiveMessageMenuId] = useState(null);

  const activeAudioRef = useRef(null);
  const mediaRecorderRef = useRef(null);
  const audioChunksRef = useRef([]);
  const recordingTimerRef = useRef(null);

  const imageInputRef = useRef(null);
  const videoInputRef = useRef(null);
  const audioInputRef = useRef(null);
  const docInputRef = useRef(null);

  const canvasRef = useRef(null);
  const isFirstLoadRef = useRef(true);

  const handleToggleVoicePlay = (msgId, audioUrl) => {
    if (!audioUrl) return;

    if (playingVoiceId === msgId) {
      if (activeAudioRef.current) {
        activeAudioRef.current.pause();
      }
      setPlayingVoiceId(null);
      return;
    }

    if (activeAudioRef.current) {
      activeAudioRef.current.pause();
    }

    try {
      const resolvedUrl = (audioUrl.startsWith('http') || audioUrl.startsWith('data:'))
        ? (audioUrl.startsWith('http://horizon-chat-1.onrender.com') ? audioUrl.replace('http://', 'https://') : audioUrl)
        : `${apiBaseUrl.replace(/\/$/, '')}/${audioUrl.replace(/^\//, '')}`;

      const audio = new Audio(resolvedUrl);
      activeAudioRef.current = audio;
      setPlayingVoiceId(msgId);
      setVoiceProgress(0);

      audio.ontimeupdate = () => {
        if (audio.duration && audio.duration > 0) {
          setVoiceProgress((audio.currentTime / audio.duration) * 100);
        }
      };

      audio.onended = () => {
        setPlayingVoiceId(null);
        setVoiceProgress(0);
      };

      audio.onerror = (e) => {
        console.error('Audio playback error:', e);
        setPlayingVoiceId(null);
        setVoiceProgress(0);
      };

      audio.play().catch((err) => {
        console.error('Audio play error:', err);
        setPlayingVoiceId(null);
      });
    } catch (e) {
      console.error(e);
      setPlayingVoiceId(null);
    }
  };

  // 1. Initial Load: Strictly 25 messages (TRD Section 3.3 & Rules Section 3)
  // 1. Initial Load: Fetch latest 100 messages and sort chronologically
  useEffect(() => {
    let isMounted = true;

    async function loadInitialMessages() {
      setLoadingInitial(true);
      try {
        const res = await fetch(`${apiBaseUrl}/api/messages/${partner.id}?limit=100`, {
          headers: { Authorization: `Bearer ${token}` }
        });
        const data = await res.json();
        if (isMounted && Array.isArray(data)) {
          // Ensure chronological ASC order (oldest to newest)
          const chronological = [...data].sort(
            (a, b) => new Date(a.createdAt || a.created_at || a.id).getTime() - new Date(b.createdAt || b.created_at || b.id).getTime()
          );
          const normalized = chronological.map(normalizeMsg).filter(Boolean);
          // Deduplicate all messages in frontend state by unique message_id
          const uniqueList = deduplicateMessages(normalized);
          // Initial history load strictly replaces rather than blindly appends to the list
          setMessages(uniqueList);
          setHasMoreOlder(normalized.length >= 100);

          // Mark incoming unread messages as read
          uniqueList.forEach((msg) => {
            if (msg.senderId === partner.id && msg.status !== 'READ' && socket) {
              socket.emit('mark_read', { messageId: msg.id, senderId: msg.senderId });
            }
          });

          // Pin view to bottom on load
          setTimeout(() => {
            if (canvasRef.current) {
              canvasRef.current.scrollTop = canvasRef.current.scrollHeight;
            }
          }, 30);
        }
      } catch (err) {
        console.error('[LOAD INITIAL MESSAGES ERROR]', err);
      } finally {
        if (isMounted) setLoadingInitial(false);
      }
    }

    if (partner?.id) {
      loadInitialMessages();
    }

    return () => {
      isMounted = false;
    };
  }, [partner.id, token, apiBaseUrl, socket]);

  // Auto-scroll to bottom on first load and new outgoing messages
  useEffect(() => {
    if (loadingInitial) return;
    if (isFirstLoadRef.current) {
      if (canvasRef.current) {
        canvasRef.current.scrollTop = canvasRef.current.scrollHeight;
      }
      isFirstLoadRef.current = false;
    }
  }, [loadingInitial, messages.length]);

  // Smooth scroll jump to quoted message with 1-second pulse highlight
  const handleJumpToMessage = (targetMsgId) => {
    if (!targetMsgId) return;
    const targetEl = document.getElementById(`msg-${targetMsgId}`);
    if (targetEl) {
      targetEl.scrollIntoView({ behavior: 'smooth', block: 'center' });
      setHighlightedMsgId(Number(targetMsgId));
      setTimeout(() => {
        setHighlightedMsgId((curr) => (curr === Number(targetMsgId) ? null : curr));
      }, 1000);
    }
  };

  // Toggle emoji reaction with optimistic UI update and REST fallback
  const handleToggleReaction = (msgId, emoji) => {
    setActiveReactionMenuId(null);
    if (!msgId || !emoji) return;

    const uId = Number(user.id);
    const targetId = Number(msgId);

    // 1. Instant Optimistic UI Update
    setMessages((prev) =>
      prev.map((m) => {
        if (Number(m.id) === targetId) {
          let curReactions = typeof m.reactions === 'string'
            ? JSON.parse(m.reactions || '{}')
            : (m.reactions ? { ...m.reactions } : {});

          // Copy existing reactions and toggle only the tapped emoji for current user
          const nextReactions = {};
          for (const [k, v] of Object.entries(curReactions)) {
            if (Array.isArray(v) && v.length > 0) {
              nextReactions[k] = v.map(Number);
            }
          }

          const hadThisEmoji = Array.isArray(nextReactions[emoji]) && nextReactions[emoji].includes(uId);
          if (hadThisEmoji) {
            nextReactions[emoji] = nextReactions[emoji].filter((id) => id !== uId);
            if (nextReactions[emoji].length === 0) {
              delete nextReactions[emoji];
            }
          } else {
            if (!nextReactions[emoji]) nextReactions[emoji] = [];
            nextReactions[emoji].push(uId);
          }

          return { ...m, reactions: nextReactions };
        }
        return m;
      })
    );

    // 2. Real-Time Socket Broadcast
    if (socket && socket.connected) {
      socket.emit('message_reaction', {
        messageId: targetId,
        recipientId: Number(partner.id),
        emoji
      });
    }

    // 3. HTTP Fallback Endpoint for Guaranteed Persistence
    fetch(`${apiBaseUrl}/api/messages/${targetId}/react`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${token}`
      },
      body: JSON.stringify({
        emoji,
        recipientId: Number(partner.id)
      })
    })
      .then((res) => res.json())
      .then((data) => {
        if (data?.reactions) {
          setMessages((prev) =>
            prev.map((m) => (Number(m.id) === targetId ? { ...m, reactions: data.reactions } : m))
          );
        }
      })
      .catch((err) => console.warn('[REACTION HTTP SYNC ERROR]', err));
  };

  // Room Subscription & Re-emit on Reconnection for Reliability
  useEffect(() => {
    if (!socket || !partner?.id) return;

    const emitJoinRoom = () => {
      const convRoom = `chat_${Math.min(Number(user.id), Number(partner.id))}_${Math.max(Number(user.id), Number(partner.id))}`;
      socket.emit('join_room', {
        partnerId: partner.id,
        roomId: convRoom
      });
      socket.emit('join', convRoom);
    };

    emitJoinRoom();
    socket.on('connect', emitJoinRoom);
    socket.on('reconnect', emitJoinRoom);
    socket.io?.on('reconnect', emitJoinRoom);

    return () => {
      socket.off('connect', emitJoinRoom);
      socket.off('reconnect', emitJoinRoom);
      socket.io?.off('reconnect', emitJoinRoom);
    };
  }, [socket, partner?.id, user?.id]);

  // 2. Socket Listeners for Real-Time Messages, Delivery Receipts, Reactions, Status Updates & Deletions
  useEffect(() => {
    if (!socket) return;

    const handleNewMessage = (rawMsg) => {
      const msg = normalizeMsg(rawMsg);
      if (!msg) return;

      // Check if this message belongs to the current open conversation
      if (msg.senderId === partner.id) {
        setMessages((prev) => {
          const index = prev.findIndex((m) => (msg.tempId && m.tempId === msg.tempId) || (msg.id && m.id === msg.id));
          if (index !== -1) {
            const next = [...prev];
            next[index] = msg;
            return next;
          }
          if (prev.some((m) => m.id === msg.id)) return prev;
          return [...prev, msg];
        });

        // 1. Immediately emit delivery receipt acknowledgment back to sender
        socket.emit('mark_delivered', { messageId: msg.id, senderId: msg.senderId });
        socket.emit('message_delivered', { messageId: msg.id, senderId: msg.senderId });

        // 2. Auto-mark as read since conversation is actively open
        socket.emit('mark_read', { messageId: msg.id, senderId: msg.senderId });
        socket.emit('mark_conversation_read', { partnerId: partner.id });

        // Scroll down smoothly
        setTimeout(() => {
          if (canvasRef.current) {
            canvasRef.current.scrollTo({
              top: canvasRef.current.scrollHeight,
              behavior: 'smooth'
            });
          }
        }, 50);
      } else if (msg.senderId === Number(user.id)) {
        // Multi-device sync or sender broadcast: reconcile with optimistic bubble
        setMessages((prev) => {
          const index = prev.findIndex((m) => (msg.tempId && m.tempId === msg.tempId) || (msg.id && m.id === msg.id));
          if (index !== -1) {
            const next = [...prev];
            next[index] = msg;
            return next;
          }
          if (prev.some((m) => m.id === msg.id)) return prev;
          return [...prev, msg];
        });
      }
    };

    const handleReactionUpdated = (payload) => {
      const mId = Number(payload?.messageId || payload?.id);
      let reactions = payload?.reactions || {};
      if (typeof reactions === 'string') {
        try {
          reactions = JSON.parse(reactions);
        } catch {
          reactions = {};
        }
      }
      if (!reactions || typeof reactions !== 'object' || Array.isArray(reactions)) {
        reactions = {};
      }
      if (!mId) return;
      setMessages((prev) =>
        prev.map((m) => (Number(m.id) === mId ? { ...m, reactions } : m))
      );
    };

    const handleReadAck = (payload) => {
      if (payload?.all) {
        setMessages((prev) => prev.map((m) => ({ ...m, status: 'READ' })));
      } else if (payload?.messageId || payload?.id) {
        const targetId = Number(payload.messageId || payload.id);
        setMessages((prev) =>
          prev.map((m) => (m.id === targetId ? { ...m, status: 'READ' } : m))
        );
      }
    };

    const handleDeliveredAck = (payload) => {
      const targetId = Number(payload?.messageId || payload?.id);
      if (!targetId) return;
      setMessages((prev) =>
        prev.map((m) => (m.id === targetId && m.status !== 'READ' ? { ...m, status: 'DELIVERED' } : m))
      );
    };

    const handleStatusUpdate = (payload) => {
      if (payload?.all && payload?.status) {
        setMessages((prev) => prev.map((m) => ({ ...m, status: payload.status })));
        return;
      }
      const targetId = Number(payload?.messageId || payload?.id);
      if (!targetId || !payload?.status) return;
      setMessages((prev) =>
        prev.map((m) => (m.id === targetId ? { ...m, status: payload.status } : m))
      );
    };

    const handleMessageDeleted = (payload) => {
      const mId = Number(payload.messageId || payload.id);
      if (payload?.expired) {
        setMessages((prev) => prev.filter((m) => m.id !== mId));
        return;
      }

      const deletedForEveryone = Boolean(payload.deletedForEveryone);
      const deletedByUsers = payload.deletedByUsers || [];

      setMessages((prev) => {
        if (deletedForEveryone) {
          return prev.map((m) => {
            if (m.id === mId) {
              return {
                ...m,
                deletedForEveryone: true,
                text: 'This message was deleted',
                messageText: 'This message was deleted',
                attachmentType: 'NONE',
                attachmentUrl: null,
                mediaUrl: null,
                thumbnailBlur: null,
                fileSizeBytes: 0
              };
            }
            return m;
          });
        } else if (deletedByUsers.includes(Number(user.id))) {
          return prev.filter((m) => m.id !== mId);
        }
        return prev;
      });
    };

    const handleStatusChanged = ({ userId, status }) => {
      if (Number(userId) === Number(partner.id)) {
        setIsPartnerOnline(status === 'online');
      }
    };

    const handleMediaViewed = ({ messageId }) => {
      setMessages((prev) =>
        prev.map((m) => (m.id === Number(messageId) ? { ...m, isViewed: true } : m))
      );
    };

    const handleMessageEdited = (payload) => {
      const mId = Number(payload?.messageId ?? payload?.id);
      const newText = payload?.messageText ?? payload?.text;
      if (!mId || !newText) return;
      setMessages((prev) =>
        prev.map((m) => (Number(m.id) === mId ? { ...m, text: newText, isEdited: true } : m))
      );
    };

    socket.on('new_message', handleNewMessage);
    socket.on('message_reacted', handleReactionUpdated);
    socket.on('message_reaction', handleReactionUpdated);
    socket.on('message_reaction_updated', handleReactionUpdated);
    socket.on('message_read_ack', handleReadAck);
    socket.on('message_read', handleReadAck);
    socket.on('message_seen_ack', handleReadAck);
    socket.on('message_seen', handleReadAck);
    socket.on('conversation_read', handleReadAck);
    socket.on('message_delivered_ack', handleDeliveredAck);
    socket.on('message_delivered', handleDeliveredAck);
    socket.on('message_status_update', handleStatusUpdate);
    socket.on('message_deleted', handleMessageDeleted);
    socket.on('message_expired', handleMessageDeleted);
    socket.on('user_status_changed', handleStatusChanged);
    socket.on('media_viewed', handleMediaViewed);
    socket.on('message_edited', handleMessageEdited);

    return () => {
      socket.off('new_message', handleNewMessage);
      socket.off('message_reacted', handleReactionUpdated);
      socket.off('message_reaction', handleReactionUpdated);
      socket.off('message_reaction_updated', handleReactionUpdated);
      socket.off('message_read_ack', handleReadAck);
      socket.off('message_read', handleReadAck);
      socket.off('message_seen_ack', handleReadAck);
      socket.off('message_seen', handleReadAck);
      socket.off('conversation_read', handleReadAck);
      socket.off('message_delivered_ack', handleDeliveredAck);
      socket.off('message_delivered', handleDeliveredAck);
      socket.off('message_status_update', handleStatusUpdate);
      socket.off('message_deleted', handleMessageDeleted);
      socket.off('message_expired', handleMessageDeleted);
      socket.off('user_status_changed', handleStatusChanged);
      socket.off('media_viewed', handleMediaViewed);
      socket.off('message_edited', handleMessageEdited);
    };
  }, [socket, partner?.id, user?.id]);

  // Foreground & Visibility Sync (catch any messages missed while tab/app was inactive)
  useEffect(() => {
    if (!partner?.id || !token) return;

    const syncMessages = async () => {
      if (document.visibilityState !== 'visible') return;
      try {
        const numericIds = messages
          .map((m) => Number(m.id))
          .filter((id) => !isNaN(id) && id > 0 && id < 1000000000000);
        const latestId = numericIds.length > 0 ? Math.max(...numericIds) : null;
        if (!latestId) return; // Prevent initial history re-fetch and duplication
        const url = `${apiBaseUrl}/api/messages/sync?targetUserId=${partner.id}&sinceId=${latestId}`;
        const res = await fetch(url, { headers: { Authorization: `Bearer ${token}` } });
        const data = await res.json();
        if (Array.isArray(data) && data.length > 0) {
          const normalized = data.map(normalizeMsg).filter(Boolean);
          setMessages((prev) => {
            const merged = deduplicateMessages([...prev, ...normalized]);
            return merged.sort(
              (a, b) => (Number(a.id) || 0) - (Number(b.id) || 0) || new Date(a.createdAt || a.id).getTime() - new Date(b.createdAt || b.id).getTime()
            );
          });
        }
      } catch (e) {
        console.warn('[FOREGROUND SYNC ERROR]', e);
      }
    };

    document.addEventListener('visibilitychange', syncMessages);
    window.addEventListener('focus', syncMessages);
    return () => {
      document.removeEventListener('visibilitychange', syncMessages);
      window.removeEventListener('focus', syncMessages);
    };
  }, [partner?.id, token, apiBaseUrl, messages.length]);

  // Message Deletion Action Handler
  const handleDeleteMessage = async (msg, mode = 'me') => {
    setActiveMessageMenuId(null);
    try {
      if (socket && socket.connected) {
        socket.emit('delete_message', {
          messageId: msg.id,
          recipientId: partner.id,
          mode
        });
      } else {
        await fetch(`${apiBaseUrl}/api/messages/${msg.id}`, {
          method: 'DELETE',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${token}`
          },
          body: JSON.stringify({ mode, recipientId: partner.id })
        });
      }

      // Optimistic update
      if (mode === 'everyone') {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === msg.id
              ? {
                  ...m,
                  deletedForEveryone: true,
                  text: 'This message was deleted',
                  attachmentType: 'NONE',
                  attachmentUrl: null,
                  mediaUrl: null,
                  thumbnailBlur: null,
                  fileSizeBytes: 0
                }
              : m
          )
        );
      } else {
        setMessages((prev) => prev.filter((m) => m.id !== msg.id));
      }
    } catch (err) {
      console.error('[DELETE MSG ERROR]', err);
    }
  };

  // 3. Reverse Cursor Pagination: Fetch older messages when scrolling to top (deduplicated)
  const handleScroll = async (e) => {
    const el = e.target;
    if (el.scrollTop < 30 && !loadingOlder && hasMoreOlder && messages.length > 0) {
      const oldestId = messages[0].id;
      setLoadingOlder(true);

      const prevScrollHeight = el.scrollHeight;
      const prevScrollTop = el.scrollTop;

      try {
        const res = await fetch(
          `${apiBaseUrl}/api/messages/${partner.id}?cursor=${oldestId}&limit=25`,
          { headers: { Authorization: `Bearer ${token}` } }
        );
        const olderBatch = await res.json();

        if (Array.isArray(olderBatch)) {
          const normalized = olderBatch.map(normalizeMsg).filter(Boolean);
          if (normalized.length < 25) {
            setHasMoreOlder(false);
          }
          if (normalized.length > 0) {
            setMessages((prev) => {
              const existingIds = new Set(prev.map((m) => m.id));
              const uniqueOlder = normalized.filter((m) => !existingIds.has(m.id));
              return [...uniqueOlder, ...prev];
            });

            // Preserve scroll position so view doesn't jump
            requestAnimationFrame(() => {
              const heightDiff = el.scrollHeight - prevScrollHeight;
              el.scrollTop = prevScrollTop + heightDiff;
            });
          }
        }
      } catch (err) {
        console.error('[LOAD OLDER MESSAGES ERROR]', err);
      } finally {
        setLoadingOlder(false);
      }
    }
  };

  // 4. Send Text Message (with edit mode, tempId reconciliation & reply support)
  const handleSendMessage = (e) => {
    e?.preventDefault();
    const text = inputText.trim();
    if (!text || !socket) return;

    if (editingMessage) {
      const targetId = editingMessage.id;
      setEditingMessage(null);
      setInputText('');
      setMessages((prev) =>
        prev.map((m) => (Number(m.id) === Number(targetId) ? { ...m, text, isEdited: true } : m))
      );
      socket.emit('edit_message', { messageId: targetId, text });
      return;
    }

    const replyId = replyingToMessage?.id || null;
    setInputText('');
    setReplyingToMessage(null);

    const tempId = `temp_${Date.now()}_${Math.random().toString(36).substring(2, 7)}`;
    const optimisticMsg = {
      id: tempId,
      tempId,
      senderId: Number(user.id),
      recipientId: Number(partner.id),
      text,
      attachmentType: 'NONE',
      attachmentUrl: null,
      thumbnailBlur: null,
      fileSizeBytes: 0,
      replyToId: replyId,
      status: isPartnerOnline ? 'DELIVERED' : 'SENT',
      createdAt: new Date().toISOString(),
      pending: true
    };

    setMessages((prev) => [...prev, optimisticMsg]);

    // Scroll to bottom
    setTimeout(() => {
      if (canvasRef.current) {
        canvasRef.current.scrollTop = canvasRef.current.scrollHeight;
      }
    }, 20);

    // Socket emit with ACK callback and tempId
    socket.emit(
      'send_message',
      {
        recipientId: partner.id,
        text,
        attachmentType: 'NONE',
        tempId,
        replyToId: replyId
      },
      (response) => {
        if (response?.success && response.message) {
          const saved = normalizeMsg(response.message);
          setMessages((prev) =>
            prev.map((m) => ((m.tempId && m.tempId === tempId) || m.id === tempId ? saved : m))
          );
          if (onMessageSent) onMessageSent();
        }
      }
    );
  };

  // 5. Cloudflare R2 Direct Binary Upload Pipeline (with compression, tempId reconciliation & reply support)
  const handleUploadAndSendMedia = async (file, category, attachmentType, viewOnce = isViewOnceSelected) => {
    if (!file || !socket) return;
    setUploadingMedia(true);

    const replyId = replyingToMessage?.id || null;
    setReplyingToMessage(null);

    const tempId = `temp_${Date.now()}_${Math.random().toString(36).substring(2, 7)}`;
    let localPreviewUrl = null;
    try {
      if (file.type && (file.type.startsWith('image/') || file.type.startsWith('video/') || file.type.startsWith('audio/'))) {
        localPreviewUrl = URL.createObjectURL(file);
      }
    } catch (e) {
      console.error(e);
    }

    const optimisticMsg = {
      id: tempId,
      tempId,
      senderId: Number(user.id),
      recipientId: Number(partner.id),
      text: file.name || (attachmentType === 'VIDEO' ? 'Video' : (attachmentType === 'AUDIO' ? 'Voice Note' : 'Attachment')),
      attachmentType,
      attachmentUrl: localPreviewUrl,
      thumbnailBlur: null,
      fileSizeBytes: file.size || 0,
      status: isPartnerOnline ? 'DELIVERED' : 'SENT',
      isViewOnce: Boolean(viewOnce),
      isViewed: false,
      replyToId: replyId,
      createdAt: new Date().toISOString(),
      pending: true
    };

    setMessages((prev) => [...prev, optimisticMsg]);
    setTimeout(() => {
      if (canvasRef.current) canvasRef.current.scrollTop = canvasRef.current.scrollHeight;
    }, 20);

    try {
      // Direct binary PUT upload to Cloudflare R2 (compressed images)
      const { publicUrl, key, fileSize } = await uploadToR2({
        file,
        uploadType: 'chat_media',
        recipientUsername: partner.username,
        mediaType: category,
        isViewOnce: Boolean(viewOnce),
        apiBaseUrl,
        token
      });

      if (!publicUrl) {
        throw new Error('Upload completed but public URL was not returned.');
      }

      socket.emit(
        'send_message',
        {
          recipientId: partner.id,
          text: file.name || (attachmentType === 'VIDEO' ? 'Video' : (attachmentType === 'AUDIO' ? 'Voice Note' : 'Attachment')),
          attachmentType,
          attachmentUrl: publicUrl,
          mediaUrl: publicUrl,
          r2Key: key,
          fileSizeBytes: fileSize || file.size || 0,
          isViewOnce: Boolean(viewOnce),
          tempId,
          replyToId: replyId
        },
        (response) => {
          if (response?.success && response.message) {
            const saved = normalizeMsg(response.message);
            setMessages((prev) =>
              prev.map((m) => ((m.tempId && m.tempId === tempId) || m.id === tempId ? saved : m))
            );
            if (onMessageSent) onMessageSent();
          }
        }
      );
    } catch (err) {
      console.error('[R2 DIRECT UPLOAD ERROR]', err);
      setMessages((prev) =>
        prev.map((m) => ((m.tempId && m.tempId === tempId) || m.id === tempId ? { ...m, text: `${m.text} (Upload failed)`, pending: false } : m))
      );
    } finally {
      setUploadingMedia(false);
      setIsViewOnceSelected(false);
      setShowAttachMenu(false);
    }
  };

  const handleFileChange = async (e, forcedCategory = null, forcedType = null) => {
    const file = e.target.files?.[0];
    if (!file) return;

    let attachmentType = forcedType;
    let category = forcedCategory;

    if (!attachmentType || !category) {
      if (file.type.startsWith('image/')) {
        attachmentType = 'IMAGE';
        category = 'image';
      } else if (file.type.startsWith('video/')) {
        attachmentType = 'VIDEO';
        category = 'video';
      } else if (file.type.startsWith('audio/')) {
        attachmentType = 'AUDIO';
        category = 'voice';
      } else {
        attachmentType = 'DOCUMENT';
        category = 'others';
      }
    }

    await handleUploadAndSendMedia(file, category, attachmentType);
    e.target.value = '';
  };

  // Voice Note Recording with MediaRecorder
  const startVoiceRecording = async () => {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      audioChunksRef.current = [];
      const mediaRecorder = new MediaRecorder(stream);
      mediaRecorderRef.current = mediaRecorder;

      mediaRecorder.ondataavailable = (e) => {
        if (e.data.size > 0) {
          audioChunksRef.current.push(e.data);
        }
      };

      mediaRecorder.onstop = async () => {
        stream.getTracks().forEach((track) => track.stop());
        if (audioChunksRef.current.length === 0) return;

        const mimeType = mediaRecorder.mimeType || 'audio/webm';
        const ext = mimeType.includes('mp4') ? 'm4a' : 'webm';
        const audioBlob = new Blob(audioChunksRef.current, { type: mimeType });
        audioBlob.name = `voice_${Date.now()}.${ext}`;

        await handleUploadAndSendMedia(audioBlob, 'voice', 'AUDIO');
      };

      mediaRecorder.start();
      setIsRecordingVoice(true);
      setRecordingDuration(0);
      recordingTimerRef.current = setInterval(() => {
        setRecordingDuration((prev) => prev + 1);
      }, 1000);
    } catch (err) {
      console.error('[VOICE RECORDING ERROR]', err);
      alert('Microphone access is required to record voice notes.');
    }
  };

  const stopVoiceRecording = () => {
    if (mediaRecorderRef.current && isRecordingVoice) {
      clearInterval(recordingTimerRef.current);
      mediaRecorderRef.current.stop();
      setIsRecordingVoice(false);
    }
  };

  const cancelVoiceRecording = () => {
    if (mediaRecorderRef.current && isRecordingVoice) {
      clearInterval(recordingTimerRef.current);
      audioChunksRef.current = [];
      try {
        mediaRecorderRef.current.stream?.getTracks()?.forEach((track) => track.stop());
      } catch (e) {
        console.error(e);
      }
      mediaRecorderRef.current = null;
      setIsRecordingVoice(false);
      setRecordingDuration(0);
    }
  };

  const formatRecordingTime = (secs) => {
    const m = Math.floor(secs / 60);
    const s = secs % 60;
    return `${m}:${s < 10 ? '0' : ''}${s}`;
  };

  // 6. Tap-to-Download Media Handler (Rules Section 3: Blurhash/Micro-Preview mandatory)
  const handleDownloadMedia = (messageId) => {
    setDownloadingMedia((prev) => ({ ...prev, [messageId]: true }));
    setTimeout(() => {
      setDownloadingMedia((prev) => ({ ...prev, [messageId]: false }));
      setDownloadedMedia((prev) => ({ ...prev, [messageId]: true }));
    }, 1200);
  };

  const formatMessageTime = (ts) => {
    if (!ts) return '';
    const d = new Date(ts);
    return isNaN(d.getTime()) ? '' : d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  };

  const formatFileSize = (bytes) => {
    if (!bytes) return '1.8 MB';
    const mb = bytes / (1024 * 1024);
    return `${mb.toFixed(1)} MB`;
  };

  return (
    <div className="horizon-direct-view">
      {/* Top App Bar (Mate UI) */}
      <div className="horizon-chat-toolbar">
        <div style={{ display: 'flex', alignItems: 'center', gap: '10px', minWidth: 0 }}>
          <button
            onClick={onBack}
            className="mate-icon-btn"
            id="btnBack"
            title="Back to conversations"
            aria-label="Back to conversations"
          >
            <ArrowLeft size={18} />
          </button>

          <div
            className="horizon-partner-info"
            onClick={() => setShowProfileModal(true)}
            style={{ cursor: 'pointer', display: 'flex', alignItems: 'center', gap: '10px', padding: '4px', borderRadius: '10px', minWidth: 0 }}
            title="View Contact Profile"
          >
            <div
              className={`horizon-cell-avatar ${isPartnerOnline ? 'online' : ''}`}
              style={{ width: '40px', height: '40px', fontSize: '14px' }}
            >
              {(partner.avatarUrl || partner.avatar_url) && !failedImages[partner.avatarUrl || partner.avatar_url] ? (
                <img
                  src={partner.avatarUrl || partner.avatar_url}
                  alt={partner.username}
                  className="horizon-avatar-img"
                  onError={() => handleImageError(partner.avatarUrl || partner.avatar_url)}
                />
              ) : (
                (partner.username || 'User').slice(0, 2).toUpperCase()
              )}
            </div>

            <div style={{ minWidth: 0 }}>
              <div style={{ fontSize: '15px', fontWeight: 700, color: '#111111', whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                {partner.displayName || partner.username}
              </div>
              <div style={{ fontSize: '12px', fontWeight: 500, color: isPartnerOnline ? '#22C55E' : 'var(--color-text-muted)' }}>
                {isPartnerOnline ? 'Online' : 'Offline'}
              </div>
            </div>
          </div>
        </div>

        <div className="horizon-toolbar-actions">
          <button
            type="button"
            className="mate-icon-btn"
            onClick={() => setShowProfileModal(true)}
            title="Voice Call / Contact Info"
            aria-label="Voice Call"
          >
            <PhPhone size={18} />
          </button>
          <button
            type="button"
            className="mate-icon-btn"
            onClick={() => setShowProfileModal(true)}
            title="Video Call / Contact Info"
            aria-label="Video Call"
          >
            <PhVideoCamera size={18} />
          </button>
        </div>
      </div>

      {/* Message Canvas (Reverse Cursor Scrollable) */}
      <div
        className="horizon-message-canvas"
        ref={canvasRef}
        onScroll={handleScroll}
        id="recyclerMessages"
      >
        {/* Loading Older Banner */}
        {loadingOlder && (
          <div style={{ display: 'flex', justifyContent: 'center', padding: '6px' }}>
            <Loader2 size={16} color="var(--color-accent-amber)" style={{ animation: 'spin 1s linear infinite' }} />
          </div>
        )}

        {!hasMoreOlder && messages.length > 0 && (
          <div className="mate-date-pill">
            Today
          </div>
        )}

        {loadingInitial ? (
          <div style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
            <Loader2 size={24} color="var(--color-accent-amber)" style={{ animation: 'spin 1s linear infinite' }} />
          </div>
        ) : messages.length === 0 ? (
          <div
            style={{
              flex: 1,
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              justifyContent: 'center',
              textAlign: 'center',
              color: 'var(--color-text-muted)',
              padding: '24px'
            }}
          >
            <div
              style={{
                width: '50px',
                height: '50px',
                borderRadius: '50%',
                backgroundColor: 'var(--color-surface)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                marginBottom: '12px',
                color: 'var(--color-accent-amber)'
              }}
            >
              <ImageIcon size={22} />
            </div>
            <p style={{ fontSize: '14px', color: 'var(--color-text-primary)', fontWeight: 600 }}>
              Say hello to @{partner.username}!
            </p>
            <p style={{ fontSize: '12px', marginTop: '4px' }}>
              Your messages sync seamlessly across all sessions.
            </p>
          </div>
        ) : (
          messages.map((msg) => {
            const isMe = Number(msg.senderId) === Number(user.id);
            const isMedia = msg.attachmentType === 'IMAGE' || Boolean(msg.thumbnailBlur);
            const isDownloaded = downloadedMedia[msg.id] || false;
            const isDownloading = downloadingMedia[msg.id] || false;
            const hasReactions = msg.reactions && Object.keys(msg.reactions).length > 0;
            const quotedMsg = msg.replyToId ? messages.find((m) => m.id === msg.replyToId) : null;

            return (
              <div key={msg.id} className={`horizon-msg-row ${isMe ? 'outgoing' : 'incoming'}`}>
                <div
                  id={`msg-${msg.id}`}
                  className={`horizon-bubble ${isMe ? 'outgoing' : 'incoming'} ${highlightedMsgId === Number(msg.id) ? 'highlighted' : ''}`}
                  onPointerDown={() => startHoldReaction(msg)}
                  onPointerUp={cancelHoldReaction}
                  onPointerLeave={cancelHoldReaction}
                  onPointerCancel={cancelHoldReaction}
                  onContextMenu={(e) => {
                    if (!msg.deletedForEveryone) {
                      e.preventDefault();
                      e.stopPropagation();
                      cancelHoldReaction();
                      setActiveReactionMenuId(activeReactionMenuId === msg.id ? null : msg.id);
                    }
                  }}
                  onDoubleClick={(e) => {
                    e.stopPropagation();
                    if (!msg.deletedForEveryone) {
                      setActiveReactionMenuId(activeReactionMenuId === msg.id ? null : msg.id);
                    }
                  }}
                >
                  {/* Floating Reaction Picker */}
                  {activeReactionMenuId === msg.id && (
                    <div
                      className={`horizon-reaction-bar ${isMe ? 'outgoing' : 'incoming'}`}
                      onClick={(e) => e.stopPropagation()}
                    >
                      {REACTION_EMOJIS.map((emoji) => {
                        const isReactedByMe = Array.isArray(msg.reactions?.[emoji]) && msg.reactions[emoji].some(id => Number(id) === Number(user.id));
                        return (
                          <button
                            key={emoji}
                            type="button"
                            className={`horizon-reaction-btn ${isReactedByMe ? 'active' : ''}`}
                            onClick={() => handleToggleReaction(msg.id, emoji)}
                            title={isReactedByMe ? `Remove ${emoji}` : `React ${emoji}`}
                          >
                            {emoji}
                          </button>
                        );
                      })}
                    </div>
                  )}

                  {/* Quoted Reply inside chat bubble (Jump & 1-Second Highlight) */}
                  {msg.replyToId ? (
                    <div
                      className="horizon-reply-quote"
                      onClick={(e) => {
                        e.stopPropagation();
                        handleJumpToMessage(msg.replyToId);
                      }}
                      title="Tap to jump to quoted message"
                    >
                      <div className="horizon-reply-quote-author">
                        {quotedMsg
                          ? (Number(quotedMsg.senderId) === Number(user.id) ? 'You' : `@${partner.username}`)
                          : 'Quoted Message'}
                      </div>
                      <div className="horizon-reply-quote-text">
                        {quotedMsg
                          ? (quotedMsg.deletedForEveryone
                              ? 'This message was deleted'
                              : (quotedMsg.text || (quotedMsg.attachmentType !== 'NONE' ? quotedMsg.attachmentType : 'Attachment')))
                          : `Message #${msg.replyToId}`}
                      </div>
                    </div>
                  ) : null}

                  {/* View Once Media Bubble Presentation (Sender is locked, only recipient can view) */}
                  {msg.isViewOnce ? (
                    <div style={{ marginBottom: '6px' }}>
                      {(!isMe && msg.isViewed) ? (
                        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', padding: '8px 12px', background: 'rgba(255,255,255,0.05)', borderRadius: '10px', color: 'var(--color-text-muted)', fontSize: '13px', cursor: 'default' }}>
                          <Eye size={16} />
                          <span>View-once photo (Opened)</span>
                        </div>
                      ) : !isMe ? (
                        <div
                          onClick={() => {
                            fetch(`${apiBaseUrl}/api/messages/${msg.id}/view-once`, {
                              method: 'POST',
                              headers: { Authorization: `Bearer ${token}` }
                            }).catch(console.error);
                            setMessages((prev) => prev.map((m) => (m.id === msg.id ? { ...m, isViewed: true } : m)));
                            setLightboxMedia({
                              type: msg.attachmentType === 'VIDEO' ? 'VIDEO' : 'IMAGE',
                              url: msg.attachmentUrl,
                              title: `1-View Media from @${partner.username}`,
                              subtitle: formatMessageTime(msg.createdAt),
                              caption: msg.text
                            });
                          }}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            gap: '8px',
                            padding: '9px 14px',
                            background: 'rgba(245, 158, 11, 0.2)',
                            border: '1px solid var(--color-accent-amber)',
                            borderRadius: '12px',
                            cursor: 'pointer',
                            color: 'var(--color-accent-amber)',
                            fontSize: '13px'
                          }}
                        >
                          <Eye size={18} />
                          <span style={{ fontWeight: 700 }}>1 Photo (Tap to view once)</span>
                        </div>
                      ) : (
                        <div style={{ display: 'flex', alignItems: 'center', gap: '8px', padding: '8px 12px', background: 'rgba(255,255,255,0.05)', borderRadius: '10px', color: 'var(--color-text-muted)', fontSize: '13px', cursor: 'default' }}>
                          <Eye size={16} color="var(--color-accent-amber)" />
                          <span>View-once photo {msg.isViewed ? '(Opened by recipient)' : '(Sent)'}</span>
                        </div>
                      )}
                    </div>
                  ) : null}

                  {/* Regular Image Card */}
                  {!msg.isViewOnce && isMedia && (
                    <div
                      className="horizon-media-card"
                      style={{ marginBottom: '6px', cursor: (isDownloaded || msg.attachmentUrl) ? 'pointer' : 'default' }}
                      onClick={() => {
                        if (isDownloaded || msg.attachmentUrl) {
                          const cleanUrl = sanitizeMediaUrl(msg.attachmentUrl);
                          const url = (cleanUrl && (cleanUrl.startsWith('http') || cleanUrl.startsWith('data:') || cleanUrl.startsWith('blob:')))
                            ? cleanUrl
                            : `${apiBaseUrl.replace(/\/$/, '')}/${(cleanUrl || '').replace(/^\//, '')}`;
                          setLightboxMedia({
                            type: 'IMAGE',
                            url: url || msg.thumbnailBlur,
                            title: `Photo from @${isMe ? 'You' : partner.username}`,
                            subtitle: formatMessageTime(msg.createdAt),
                            caption: msg.text
                          });
                        }
                      }}
                    >
                      <div className="horizon-blur-container">
                        {failedImages[msg.attachmentUrl || msg.id] ? (
                          <div style={{ padding: '20px', textAlign: 'center', color: 'var(--color-text-muted)', fontSize: '13px' }}>
                            Image unavailable
                          </div>
                        ) : (
                          <img
                            src={isDownloaded || msg.attachmentUrl ? sanitizeMediaUrl(msg.attachmentUrl) : msg.thumbnailBlur}
                            alt="Attachment preview"
                            className="horizon-blur-img revealed"
                            onError={() => handleImageError(msg.attachmentUrl || msg.id)}
                          />
                        )}
                      </div>
                    </div>
                  )}

                  {/* Voice Note Audio Card */}
                  {msg.attachmentType === 'AUDIO' && (
                    <div className="horizon-voice-note-card" style={{ marginBottom: '6px' }}>
                      <button
                        type="button"
                        onClick={() => handleToggleVoicePlay(msg.id, sanitizeMediaUrl(msg.attachmentUrl))}
                        className="horizon-voice-play-btn"
                        title={playingVoiceId === msg.id ? "Pause" : "Play voice note"}
                      >
                        {playingVoiceId === msg.id ? <Pause size={18} /> : <Play size={18} />}
                      </button>
                      <div className="horizon-voice-track">
                        <div
                          className="horizon-voice-progress"
                          style={{ width: `${playingVoiceId === msg.id ? voiceProgress : 0}%` }}
                        />
                      </div>
                      <span className="horizon-voice-duration">
                        {msg.text || '0:10'}
                      </span>
                      <Mic size={16} className="horizon-voice-mic" />
                    </div>
                  )}

                  {/* Video Attachment Card */}
                  {msg.attachmentType === 'VIDEO' && (
                    <div
                      className="horizon-media-card"
                      style={{ marginBottom: '6px', borderRadius: '12px', overflow: 'hidden', cursor: 'pointer' }}
                      onClick={() => {
                        if (msg.attachmentUrl) {
                          const cleanUrl = sanitizeMediaUrl(msg.attachmentUrl);
                          const url = (cleanUrl && (cleanUrl.startsWith('http') || cleanUrl.startsWith('data:') || cleanUrl.startsWith('blob:')))
                            ? cleanUrl
                            : `${apiBaseUrl.replace(/\/$/, '')}/${cleanUrl.replace(/^\//, '')}`;
                          setLightboxMedia({
                            type: 'VIDEO',
                            url,
                            title: `Video from @${isMe ? 'You' : partner.username}`,
                            subtitle: formatMessageTime(msg.createdAt),
                            caption: msg.text
                          });
                        }
                      }}
                    >
                      {msg.attachmentUrl ? (
                        <video
                          src={sanitizeMediaUrl(msg.attachmentUrl).startsWith('http') ? sanitizeMediaUrl(msg.attachmentUrl) : `${apiBaseUrl.replace(/\/$/, '')}/${sanitizeMediaUrl(msg.attachmentUrl).replace(/^\//, '')}`}
                          controls
                          preload="auto"
                          playsInline
                          style={{ width: '100%', maxHeight: '240px', borderRadius: '12px', display: 'block', backgroundColor: '#000' }}
                          poster={msg.thumbnailBlur || undefined}
                        />
                      ) : (
                        <div style={{ padding: '16px', display: 'flex', alignItems: 'center', gap: '8px', color: 'var(--color-accent-amber)' }}>
                          <FilmStrip size={20} weight="duotone" />
                          <span style={{ fontSize: '13px' }}>Video Attachment ({formatFileSize(msg.fileSizeBytes)})</span>
                        </div>
                      )}
                    </div>
                  )}

                  {/* Document Attachment Card */}
                  {msg.attachmentType === 'DOCUMENT' && (
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: '10px',
                        padding: '10px 14px',
                        borderRadius: '12px',
                        background: 'rgba(245, 158, 11, 0.12)',
                        border: '1px solid rgba(245, 158, 11, 0.3)',
                        marginBottom: '6px',
                        cursor: msg.attachmentUrl ? 'pointer' : 'default'
                      }}
                      onClick={() => {
                        if (msg.attachmentUrl) {
                          const url = msg.attachmentUrl.startsWith('http') ? msg.attachmentUrl : `${apiBaseUrl.replace(/\/$/, '')}/${msg.attachmentUrl.replace(/^\//, '')}`;
                          window.open(url, '_blank');
                        }
                      }}
                    >
                      <div
                        style={{
                          width: '36px',
                          height: '36px',
                          borderRadius: '8px',
                          background: 'linear-gradient(135deg, #F59E0B, #EA580C)',
                          display: 'flex',
                          alignItems: 'center',
                          justifyContent: 'center',
                          color: '#fff',
                          flexShrink: 0
                        }}
                      >
                        <PhFileText size={20} weight="duotone" />
                      </div>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div style={{ fontSize: '13px', fontWeight: 600, color: '#F8FAFC', textOverflow: 'ellipsis', overflow: 'hidden', whiteSpace: 'nowrap' }}>
                          {msg.text || 'Document Attachment'}
                        </div>
                        <div style={{ fontSize: '11px', color: '#94A3B8' }}>
                          {formatFileSize(msg.fileSizeBytes)} • Tap to download
                        </div>
                      </div>
                      <Download size={16} color="#F59E0B" />
                    </div>
                  )}

                  {/* Message Text / Deleted Notice Strictly in Italics */}
                  {msg.deletedForEveryone ? (
                    <div className="horizon-bubble-deleted-text" style={{ fontStyle: 'italic', opacity: 0.7, display: 'flex', alignItems: 'center', gap: '6px' }}>
                      <span>This message was deleted</span>
                    </div>
                  ) : (
                    msg.attachmentType !== 'AUDIO' && msg.attachmentType !== 'DOCUMENT' && (
                      msg.text ? (
                        <div className="horizon-bubble-text">{msg.text}</div>
                      ) : (!isMedia && msg.attachmentType !== 'VIDEO') ? (
                        <div className="horizon-bubble-text" style={{ fontStyle: 'italic', opacity: 0.7 }}>
                          (Empty message)
                        </div>
                      ) : null
                    )
                  )}

                  {/* Metadata (Timestamp + Status Ticks + Message Options Trigger) */}
                  <div className="horizon-bubble-meta" style={{ display: 'flex', alignItems: 'center', justifyContent: 'flex-end', gap: '4px' }}>
                    {msg.isEdited && !msg.deletedForEveryone && (
                      <span style={{ fontStyle: 'italic', opacity: 0.75 }}>edited ·</span>
                    )}
                    <span>{formatMessageTime(msg.createdAt)}</span>

                    {isMe && (
                      <span className={`horizon-tick ${msg.status === 'READ' ? 'read' : (msg.status === 'DELIVERED' ? 'delivered' : 'sent')}`} title={msg.status}>
                        {msg.pending ? (
                          <Clock size={12} />
                        ) : msg.status === 'SENT' ? (
                          <Check size={13} />
                        ) : (
                          <CheckCheck size={13} />
                        )}
                      </span>
                    )}

                    {/* Direct Quick Reaction Trigger */}
                    {!msg.deletedForEveryone && (
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          setActiveReactionMenuId(activeReactionMenuId === msg.id ? null : msg.id);
                          setActiveMessageMenuId(null);
                        }}
                        style={{
                          background: 'none',
                          border: 'none',
                          padding: '2px',
                          color: activeReactionMenuId === msg.id ? 'var(--color-accent-amber)' : 'var(--color-text-muted)',
                          cursor: 'pointer',
                          display: 'flex',
                          alignItems: 'center',
                          opacity: 0.8,
                          marginLeft: '4px'
                        }}
                        title="React"
                      >
                        <Smile size={12} />
                      </button>
                    )}

                    {/* Context Action Menu Trigger */}
                    {!msg.deletedForEveryone && (
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          setActiveMessageMenuId(activeMessageMenuId === msg.id ? null : msg.id);
                        }}
                        style={{
                          background: 'none',
                          border: 'none',
                          padding: '2px',
                          color: 'var(--color-text-muted)',
                          cursor: 'pointer',
                          display: 'flex',
                          alignItems: 'center',
                          opacity: 0.7,
                          marginLeft: '2px'
                        }}
                        title="Message Options"
                      >
                        <Share2 size={11} />
                      </button>
                    )}
                  </div>

                  {/* Reactions Badge */}
                  {hasReactions && (
                    <div
                      className="horizon-reactions-badge"
                      onClick={(e) => {
                        e.stopPropagation();
                        setActiveReactionMenuId(activeReactionMenuId === msg.id ? null : msg.id);
                      }}
                      title="Click to react"
                    >
                      {Object.entries(msg.reactions || {}).map(([emoji, users]) => {
                        if (!Array.isArray(users) || users.length === 0) return null;
                        const isMine = users.some(id => Number(id) === Number(user.id));
                        return (
                          <span
                            key={emoji}
                            className={`horizon-reaction-chip ${isMine ? 'mine' : ''}`}
                            onClick={(e) => {
                              e.stopPropagation();
                              handleToggleReaction(msg.id, emoji);
                            }}
                            title={isMine ? `Remove ${emoji}` : `Add ${emoji}`}
                          >
                            {emoji} {users.length > 1 ? users.length : ''}
                          </span>
                        );
                      })}
                    </div>
                  )}

                  {/* Options Menu Popover (Reply, React, Delete) */}
                  {activeMessageMenuId === msg.id && (
                    <div
                      style={{
                        position: 'absolute',
                        right: isMe ? '0' : 'auto',
                        left: isMe ? 'auto' : '0',
                        bottom: '100%',
                        marginBottom: '6px',
                        background: '#1E293B',
                        border: '1px solid rgba(255,255,255,0.12)',
                        borderRadius: '10px',
                        padding: '6px',
                        display: 'flex',
                        flexDirection: 'column',
                        gap: '4px',
                        zIndex: 30,
                        boxShadow: '0 8px 24px rgba(0,0,0,0.4)',
                        minWidth: '160px'
                      }}
                      onClick={(e) => e.stopPropagation()}
                    >
                      {/* 1. Reply / Quote Action */}
                      <button
                        type="button"
                        onClick={() => {
                          setReplyingToMessage(msg);
                          setActiveMessageMenuId(null);
                        }}
                        style={{
                          background: 'none',
                          border: 'none',
                          color: '#F8FAFC',
                          padding: '6px 10px',
                          textAlign: 'left',
                          fontSize: '12px',
                          cursor: 'pointer',
                          borderRadius: '6px',
                          display: 'flex',
                          alignItems: 'center',
                          gap: '8px'
                        }}
                        onMouseEnter={(e) => e.currentTarget.style.background = 'rgba(255,255,255,0.08)'}
                        onMouseLeave={(e) => e.currentTarget.style.background = 'none'}
                      >
                        <ArrowBendUpLeft size={14} weight="duotone" color="var(--color-accent-amber)" />
                        <span>Reply</span>
                      </button>

                      {/* 2. Emoji Reaction Action */}
                      <button
                        type="button"
                        onClick={() => {
                          setActiveReactionMenuId(msg.id);
                          setActiveMessageMenuId(null);
                        }}
                        style={{
                          background: 'none',
                          border: 'none',
                          color: '#F8FAFC',
                          padding: '6px 10px',
                          textAlign: 'left',
                          fontSize: '12px',
                          cursor: 'pointer',
                          borderRadius: '6px',
                          display: 'flex',
                          alignItems: 'center',
                          gap: '8px'
                        }}
                        onMouseEnter={(e) => e.currentTarget.style.background = 'rgba(255,255,255,0.08)'}
                        onMouseLeave={(e) => e.currentTarget.style.background = 'none'}
                      >
                        <Smiley size={14} weight="duotone" color="var(--color-accent-amber)" />
                        <span>Add Reaction</span>
                      </button>

                      {/* 2b. Edit Message Action */}
                      {isMe && !msg.deletedForEveryone && msg.attachmentType === 'NONE' && msg.text && (
                        <button
                          type="button"
                          onClick={() => {
                            setReplyingToMessage(null);
                            setEditingMessage(msg);
                            setInputText(msg.text);
                            setActiveMessageMenuId(null);
                          }}
                          style={{
                            background: 'none',
                            border: 'none',
                            color: '#F8FAFC',
                            padding: '6px 10px',
                            textAlign: 'left',
                            fontSize: '12px',
                            cursor: 'pointer',
                            borderRadius: '6px',
                            display: 'flex',
                            alignItems: 'center',
                            gap: '8px'
                          }}
                          onMouseEnter={(e) => e.currentTarget.style.background = 'rgba(255,255,255,0.08)'}
                          onMouseLeave={(e) => e.currentTarget.style.background = 'none'}
                        >
                          <PencilSimple size={14} weight="duotone" color="var(--color-accent-amber)" />
                          <span>Edit</span>
                        </button>
                      )}

                      {/* 3. Delete for me */}
                      <button
                        type="button"
                        onClick={() => handleDeleteMessage(msg, 'me')}
                        style={{
                          background: 'none',
                          border: 'none',
                          color: '#F8FAFC',
                          padding: '6px 10px',
                          textAlign: 'left',
                          fontSize: '12px',
                          cursor: 'pointer',
                          borderRadius: '6px',
                          display: 'flex',
                          alignItems: 'center',
                          gap: '8px'
                        }}
                        onMouseEnter={(e) => e.currentTarget.style.background = 'rgba(255,255,255,0.08)'}
                        onMouseLeave={(e) => e.currentTarget.style.background = 'none'}
                      >
                        <Trash size={14} weight="duotone" color="#94A3B8" />
                        <span>Delete for me</span>
                      </button>

                      {/* 4. Delete for everyone condition */}
                      {(() => {
                        const createdAtMs = new Date(msg.createdAt).getTime();
                        const now = Date.now();
                        const sentWithin60m = (now - createdAtMs) <= 60 * 60 * 1000;
                        const seenWithin7m = !msg.readAt || ((now - new Date(msg.readAt).getTime()) <= 7 * 60 * 1000);
                        const eligible = isMe && sentWithin60m && seenWithin7m;

                        if (!eligible) return null;

                        return (
                          <button
                            type="button"
                            onClick={() => handleDeleteMessage(msg, 'everyone')}
                            style={{
                              background: 'none',
                              border: 'none',
                              color: '#EF4444',
                              padding: '6px 10px',
                              textAlign: 'left',
                              fontSize: '12px',
                              cursor: 'pointer',
                              borderRadius: '6px',
                              display: 'flex',
                              alignItems: 'center',
                              gap: '8px'
                            }}
                            onMouseEnter={(e) => e.currentTarget.style.background = 'rgba(239, 68, 68, 0.12)'}
                            onMouseLeave={(e) => e.currentTarget.style.background = 'none'}
                          >
                            <Trash size={14} weight="duotone" color="#EF4444" />
                            <span>Delete for everyone</span>
                          </button>
                        );
                      })()}
                    </div>
                  )}
                </div>
              </div>
            );
          })
        )}
      </div>

      {/* Edit Bar Preview */}
      {editingMessage && (
        <div className="horizon-reply-banner">
          <div className="horizon-reply-banner-content">
            <div className="horizon-reply-banner-author">
              Editing message
            </div>
            <div className="horizon-reply-banner-snippet">
              {editingMessage.text}
            </div>
          </div>
          <button
            type="button"
            className="horizon-reply-banner-close"
            onClick={() => {
              setEditingMessage(null);
              setInputText('');
            }}
            title="Cancel edit"
          >
            <X size={16} />
          </button>
        </div>
      )}

      {/* Reply Bar Preview (Above text input dock - no line-clamp / truncation so entire message is visible) */}
      {replyingToMessage && (
        <div className="horizon-reply-banner">
          <div className="horizon-reply-banner-content">
            <div className="horizon-reply-banner-author">
              Replying to {Number(replyingToMessage.senderId) === Number(user.id) ? 'yourself' : `@${partner.username}`}
            </div>
            <div className="horizon-reply-banner-snippet">
              {replyingToMessage.deletedForEveryone
                ? 'This message was deleted'
                : (replyingToMessage.text || (replyingToMessage.attachmentType !== 'NONE' ? replyingToMessage.attachmentType : 'Attachment'))}
            </div>
          </div>
          <button
            type="button"
            className="horizon-reply-banner-close"
            onClick={() => setReplyingToMessage(null)}
            title="Cancel reply"
          >
            <X size={16} />
          </button>
        </div>
      )}

      {/* Hidden File Pickers for Dedicated Categories */}
      <input
        type="file"
        ref={imageInputRef}
        onChange={(e) => handleFileChange(e, 'image', 'IMAGE')}
        accept="image/*"
        style={{ display: 'none' }}
      />
      <input
        type="file"
        ref={videoInputRef}
        onChange={(e) => handleFileChange(e, 'video', 'VIDEO')}
        accept="video/*"
        style={{ display: 'none' }}
      />
      <input
        type="file"
        ref={audioInputRef}
        onChange={(e) => handleFileChange(e, 'voice', 'AUDIO')}
        accept="audio/*"
        style={{ display: 'none' }}
      />
      <input
        type="file"
        ref={docInputRef}
        onChange={(e) => handleFileChange(e, 'others', 'DOCUMENT')}
        accept="application/pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.txt,.zip"
        style={{ display: 'none' }}
      />

      {/* Attachment Popover Menu */}
      {showAttachMenu && (
        <div
          style={{
            padding: '12px 16px',
            backgroundColor: 'var(--color-surface-elevated)',
            borderTop: '1px solid rgba(245, 158, 11, 0.25)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-around',
            gap: '8px',
            animation: 'fadeIn 0.2s ease'
          }}
        >
          <button
            type="button"
            onClick={() => imageInputRef.current?.click()}
            style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '6px', background: 'none', border: 'none', color: '#F8FAFC', cursor: 'pointer' }}
          >
            <div style={{ width: '42px', height: '42px', borderRadius: '50%', background: 'rgba(59, 130, 246, 0.2)', border: '1px solid #3B82F6', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#60A5FA' }}>
              <PhImage size={20} weight="duotone" />
            </div>
            <span style={{ fontSize: '11px', fontWeight: 600 }}>Photos</span>
          </button>

          <button
            type="button"
            onClick={() => videoInputRef.current?.click()}
            style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '6px', background: 'none', border: 'none', color: '#F8FAFC', cursor: 'pointer' }}
          >
            <div style={{ width: '42px', height: '42px', borderRadius: '50%', background: 'rgba(239, 68, 68, 0.2)', border: '1px solid #EF4444', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#F87171' }}>
              <FilmStrip size={20} weight="duotone" />
            </div>
            <span style={{ fontSize: '11px', fontWeight: 600 }}>Videos</span>
          </button>

          <button
            type="button"
            onClick={() => audioInputRef.current?.click()}
            style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '6px', background: 'none', border: 'none', color: '#F8FAFC', cursor: 'pointer' }}
          >
            <div style={{ width: '42px', height: '42px', borderRadius: '50%', background: 'rgba(168, 85, 247, 0.2)', border: '1px solid #A855F7', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#C084FC' }}>
              <Microphone size={20} weight="duotone" />
            </div>
            <span style={{ fontSize: '11px', fontWeight: 600 }}>Audio</span>
          </button>

          <button
            type="button"
            onClick={() => docInputRef.current?.click()}
            style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '6px', background: 'none', border: 'none', color: '#F8FAFC', cursor: 'pointer' }}
          >
            <div style={{ width: '42px', height: '42px', borderRadius: '50%', background: 'rgba(168, 85, 247, 0.2)', border: '1px solid #A855F7', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#C084FC' }}>
              <PhFileText size={20} weight="duotone" />
            </div>
            <span style={{ fontSize: '11px', fontWeight: 600 }}>Document</span>
          </button>

          <button
            type="button"
            onClick={() => setIsViewOnceSelected(!isViewOnceSelected)}
            style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '6px', background: 'none', border: 'none', color: isViewOnceSelected ? 'var(--color-accent-amber)' : '#94A3B8', cursor: 'pointer' }}
          >
            <div style={{ width: '42px', height: '42px', borderRadius: '50%', background: isViewOnceSelected ? 'rgba(245, 158, 11, 0.3)' : 'rgba(255,255,255,0.06)', border: `1px solid ${isViewOnceSelected ? 'var(--color-accent-amber)' : 'rgba(255,255,255,0.1)'}`, display: 'flex', alignItems: 'center', justifyContent: 'center', color: isViewOnceSelected ? 'var(--color-accent-amber)' : '#94A3B8' }}>
              <PhEye size={20} weight="duotone" />
            </div>
            <span style={{ fontSize: '11px', fontWeight: 600 }}>{isViewOnceSelected ? '1-View: ON' : '1-View: OFF'}</span>
          </button>
        </div>
      )}

      {/* Horizontal Input Dock (activity_chat.xml) */}
      <form onSubmit={handleSendMessage} className="horizon-input-dock">
        {isRecordingVoice ? (
          /* Live Voice Recording UI */
          <div style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '0 8px', gap: '12px' }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: '8px', color: '#EF4444' }}>
              <Radio size={18} style={{ animation: 'pulse 1s infinite' }} />
              <span style={{ fontWeight: 700, fontSize: '14px', fontFamily: 'monospace' }}>
                {formatRecordingTime(recordingDuration)}
              </span>
            </div>

            <span style={{ fontSize: '12px', color: 'var(--color-text-muted)' }}>
              Recording voice note...
            </span>

            <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              <button
                type="button"
                onClick={cancelVoiceRecording}
                style={{ background: 'none', border: 'none', color: '#EF4444', padding: '6px', cursor: 'pointer' }}
                title="Cancel Recording"
              >
                <Trash2 size={18} />
              </button>
              <button
                type="button"
                onClick={stopVoiceRecording}
                className="horizon-send-fab"
                style={{ width: '36px', height: '36px' }}
                title="Send Voice Note"
              >
                <Send size={16} />
              </button>
            </div>
          </div>
        ) : (
          /* Mate Pill Composer */
          <div className="horizon-composer-pill">
            <button
              type="button"
              onClick={() => setShowAttachMenu(!showAttachMenu)}
              aria-label="Attach Media"
              title="Attach Media"
              id="btnAttachMedia"
              style={{
                width: '34px',
                height: '34px',
                borderRadius: '50%',
                border: '1px solid var(--color-border)',
                backgroundColor: showAttachMenu || isViewOnceSelected ? '#111111' : '#FFFFFF',
                color: showAttachMenu || isViewOnceSelected ? '#FFFFFF' : '#111111',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                cursor: 'pointer',
                flexShrink: 0
              }}
            >
              <PhPlus size={16} />
            </button>

            {isViewOnceSelected && (
              <span style={{ padding: '2px 8px', backgroundColor: 'var(--pastel-yellow)', borderRadius: '999px', fontSize: '11px', color: '#111111', fontWeight: 600, flexShrink: 0 }}>
                1-View
              </span>
            )}

            <input
              id="etMessageInput"
              type="text"
              className="horizon-input-box"
              style={{ border: 'none', background: 'transparent', padding: '6px 8px' }}
              placeholder={uploadingMedia ? 'Uploading...' : 'Message...'}
              disabled={uploadingMedia}
              value={inputText}
              onChange={(e) => setInputText(e.target.value)}
              autoComplete="off"
            />

            <button
              type="button"
              onClick={startVoiceRecording}
              className="horizon-dock-clip"
              style={{ color: '#111111', padding: '6px' }}
              title="Record Voice Note"
              aria-label="Record Voice Note"
              id="btnRecordVoice"
            >
              <Microphone size={19} />
            </button>

            <button
              type="submit"
              disabled={uploadingMedia || !inputText.trim()}
              className="horizon-send-fab"
              style={{
                width: '36px',
                height: '36px',
                backgroundColor: '#111111',
                opacity: inputText.trim() ? 1 : 0.35
              }}
              id="btnSendMessage"
              title="Send Message"
              aria-label="Send Message"
            >
              <PaperPlaneTilt size={16} weight="fill" style={{ marginLeft: '1px' }} />
            </button>
          </div>
        )}
      </form>

      {/* Full-Screen Interactive Player & Photo Viewer Modal (Orientation Respecting Fixed Overlay) */}
      {lightboxMedia && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            width: '100vw',
            height: '100dvh',
            zIndex: 99999,
            backgroundColor: '#000000',
            display: 'flex',
            flexDirection: 'column',
            justifyContent: 'space-between',
            overflow: 'hidden',
            touchAction: 'pan-y'
          }}
        >
          {/* Top Bar */}
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              padding: '14px 18px',
              background: 'linear-gradient(180deg, rgba(14,22,38,0.95) 0%, rgba(14,22,38,0.6) 80%, transparent 100%)',
              zIndex: 10
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
              <button
                onClick={() => setLightboxMedia(null)}
                style={{
                  background: 'rgba(255, 255, 255, 0.1)',
                  border: 'none',
                  borderRadius: '50%',
                  width: '36px',
                  height: '36px',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  color: '#fff',
                  cursor: 'pointer'
                }}
                title="Back"
              >
                <ArrowLeft size={20} />
              </button>
              <div>
                <div style={{ fontSize: '15px', fontWeight: 700, color: '#F8FAFC' }}>
                  {lightboxMedia.title}
                </div>
                <div style={{ fontSize: '11px', color: '#94A3B8' }}>
                  {lightboxMedia.subtitle || 'Horizon Media'}
                </div>
              </div>
            </div>

            <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
              <button
                onClick={() => {
                  const a = document.createElement('a');
                  a.href = lightboxMedia.url;
                  a.download = `horizon_${lightboxMedia.type.toLowerCase()}_${Date.now()}`;
                  a.target = '_blank';
                  document.body.appendChild(a);
                  a.click();
                  document.body.removeChild(a);
                }}
                style={{
                  background: 'linear-gradient(135deg, #F59E0B, #EA580C)',
                  border: 'none',
                  borderRadius: '20px',
                  padding: '8px 16px',
                  display: 'flex',
                  alignItems: 'center',
                  gap: '6px',
                  color: '#fff',
                  fontWeight: 600,
                  fontSize: '13px',
                  cursor: 'pointer'
                }}
                title="Save / Download to Gallery"
              >
                <Download size={16} />
                <span>Save</span>
              </button>

              {lightboxMedia.type !== 'VIDEO' && (
                <div style={{ display: 'flex', alignItems: 'center', gap: '6px', marginRight: '6px', background: 'rgba(255,255,255,0.1)', padding: '4px 8px', borderRadius: '20px' }}>
                  <button
                    onClick={() => setZoomScale((s) => Math.max(1, +(s - 0.5).toFixed(2)))}
                    disabled={zoomScale <= 1}
                    style={{ background: 'none', border: 'none', color: zoomScale <= 1 ? '#64748B' : '#fff', cursor: zoomScale <= 1 ? 'default' : 'pointer', padding: '2px', display: 'flex' }}
                    title="Zoom Out"
                  >
                    <ZoomOut size={16} />
                  </button>
                  <span style={{ fontSize: '11px', fontWeight: 600, color: '#F8FAFC', minWidth: '38px', textAlign: 'center' }}>
                    {Math.round(zoomScale * 100)}%
                  </span>
                  <button
                    onClick={() => setZoomScale((s) => Math.min(5, +(s + 0.5).toFixed(2)))}
                    disabled={zoomScale >= 5}
                    style={{ background: 'none', border: 'none', color: zoomScale >= 5 ? '#64748B' : '#fff', cursor: zoomScale >= 5 ? 'default' : 'pointer', padding: '2px', display: 'flex' }}
                    title="Zoom In"
                  >
                    <ZoomIn size={16} />
                  </button>
                  {zoomScale !== 1 && (
                    <button
                      onClick={() => {
                        setZoomScale(1);
                        setZoomPan({ x: 0, y: 0 });
                      }}
                      style={{ background: 'none', border: 'none', color: '#F59E0B', cursor: 'pointer', padding: '2px', display: 'flex', marginLeft: '4px' }}
                      title="Reset Zoom"
                    >
                      <RotateCcw size={14} />
                    </button>
                  )}
                </div>
              )}

              <button
                onClick={() => {
                  setLightboxMedia(null);
                  setZoomScale(1);
                  setZoomPan({ x: 0, y: 0 });
                }}
                style={{
                  background: 'rgba(255, 255, 255, 0.15)',
                  border: 'none',
                  borderRadius: '50%',
                  width: '36px',
                  height: '36px',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  color: '#fff',
                  cursor: 'pointer'
                }}
                title="Close"
              >
                <X size={20} />
              </button>
            </div>
          </div>

          {/* Media Canvas with Interactive Zoom & Pan */}
          <div
            style={{
              flex: 1,
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              overflow: 'hidden',
              padding: '12px',
              cursor: lightboxMedia.type !== 'VIDEO' && zoomScale > 1 ? (isPanning ? 'grabbing' : 'grab') : 'default'
            }}
            onWheel={(e) => {
              if (lightboxMedia.type !== 'VIDEO') {
                e.preventDefault();
                const delta = e.deltaY < 0 ? 0.25 : -0.25;
                setZoomScale((s) => Math.min(5, Math.max(1, +(s + delta).toFixed(2))));
                if (zoomScale <= 1.25 && delta < 0) {
                  setZoomPan({ x: 0, y: 0 });
                }
              }
            }}
            onMouseDown={(e) => {
              if (lightboxMedia.type !== 'VIDEO' && zoomScale > 1) {
                setIsPanning(true);
                setPanStart({ x: e.clientX - zoomPan.x, y: e.clientY - zoomPan.y });
              }
            }}
            onMouseMove={(e) => {
              if (isPanning && zoomScale > 1) {
                setZoomPan({ x: e.clientX - panStart.x, y: e.clientY - panStart.y });
              }
            }}
            onMouseUp={() => setIsPanning(false)}
            onMouseLeave={() => setIsPanning(false)}
            onTouchStart={(e) => {
              if (lightboxMedia.type !== 'VIDEO' && e.touches.length === 1 && zoomScale > 1) {
                setIsPanning(true);
                setPanStart({ x: e.touches[0].clientX - zoomPan.x, y: e.touches[0].clientY - zoomPan.y });
              }
            }}
            onTouchMove={(e) => {
              if (isPanning && zoomScale > 1 && e.touches.length === 1) {
                setZoomPan({ x: e.touches[0].clientX - panStart.x, y: e.touches[0].clientY - panStart.y });
              }
            }}
            onTouchEnd={() => setIsPanning(false)}
          >
            {lightboxMedia.type === 'VIDEO' ? (
              <video
                src={lightboxMedia.url}
                controls
                autoPlay
                preload="auto"
                playsInline
                style={{
                  maxWidth: '100%',
                  maxHeight: '100%',
                  objectFit: 'contain',
                  borderRadius: '8px',
                  backgroundColor: '#000'
                }}
              />
            ) : failedImages[lightboxMedia.url] ? (
              <div style={{ color: '#F8FAFC', padding: '40px', textAlign: 'center', fontSize: '15px' }}>
                Unable to load full-size image.
              </div>
            ) : (
              <img
                src={lightboxMedia.url}
                alt="Full size media"
                onError={() => handleImageError(lightboxMedia.url)}
                style={{
                  maxWidth: '100%',
                  maxHeight: '100%',
                  objectFit: 'contain',
                  borderRadius: '8px',
                  transform: `translate(${zoomPan.x}px, ${zoomPan.y}px) scale(${zoomScale})`,
                  transition: isPanning ? 'none' : 'transform 0.15s ease-out',
                  userSelect: 'none',
                  pointerEvents: 'auto'
                }}
                onDoubleClick={() => {
                  if (zoomScale > 1) {
                    setZoomScale(1);
                    setZoomPan({ x: 0, y: 0 });
                  } else {
                    setZoomScale(2);
                  }
                }}
              />
            )}
          </div>

          {/* Bottom Caption Bar */}
          {lightboxMedia.caption && (
            <div
              style={{
                padding: '14px 20px',
                background: 'rgba(22, 34, 56, 0.85)',
                color: '#F8FAFC',
                fontSize: '14px',
                textAlign: 'center',
                borderTop: '1px solid rgba(255,255,255,0.08)'
              }}
            >
              {lightboxMedia.caption}
            </div>
          )}
        </div>
      )}

      {/* Dedicated User Profile Modal / Drawer */}
      {showProfileModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            zIndex: 9998,
            backgroundColor: 'rgba(10, 15, 29, 0.75)',
            backdropFilter: 'blur(6px)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            padding: '16px'
          }}
          onClick={() => setShowProfileModal(false)}
        >
          <div
            style={{
              width: '100%',
              maxWidth: '440px',
              maxHeight: '90vh',
              backgroundColor: '#1E293B',
              borderRadius: '16px',
              border: '1px solid rgba(255,255,255,0.1)',
              display: 'flex',
              flexDirection: 'column',
              overflow: 'hidden',
              boxShadow: '0 20px 40px rgba(0,0,0,0.5)'
            }}
            onClick={(e) => e.stopPropagation()}
          >
            {/* Modal Header */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '16px 20px',
                borderBottom: '1px solid rgba(255,255,255,0.08)'
              }}
            >
              <div style={{ fontSize: '16px', fontWeight: 700, color: '#F8FAFC' }}>
                Contact Info
              </div>
              <button
                onClick={() => setShowProfileModal(false)}
                style={{
                  background: 'none',
                  border: 'none',
                  color: '#94A3B8',
                  cursor: 'pointer',
                  padding: '4px'
                }}
              >
                <X size={20} />
              </button>
            </div>

            {/* Modal Body */}
            <div style={{ overflowY: 'auto', padding: '20px', display: 'flex', flexDirection: 'column', gap: '20px' }}>
              {/* Profile Card */}
              <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', textAlign: 'center' }}>
                <div
                  style={{
                    width: '80px',
                    height: '80px',
                    borderRadius: '50%',
                    background: 'linear-gradient(135deg, #F59E0B, #EA580C)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: '28px',
                    fontWeight: 700,
                    color: '#fff',
                    marginBottom: '12px',
                    overflow: 'hidden',
                    border: '2px solid var(--color-accent-amber)'
                  }}
                >
                  {(partner.avatarUrl || partner.avatar_url) && !failedImages[partner.avatarUrl || partner.avatar_url] ? (
                    <img
                      src={partner.avatarUrl || partner.avatar_url}
                      alt={partner.username}
                      className="horizon-avatar-img"
                      onError={() => handleImageError(partner.avatarUrl || partner.avatar_url)}
                    />
                  ) : (
                    (partner.username || 'User').slice(0, 2).toUpperCase()
                  )}
                </div>
                <div style={{ fontSize: '18px', fontWeight: 700, color: '#F8FAFC' }}>
                  @{partner.username}
                </div>
                <div
                  style={{
                    display: 'inline-flex',
                    alignItems: 'center',
                    gap: '6px',
                    marginTop: '6px',
                    padding: '4px 12px',
                    borderRadius: '12px',
                    backgroundColor: isPartnerOnline ? 'rgba(16, 185, 129, 0.15)' : 'rgba(148, 163, 184, 0.15)',
                    color: isPartnerOnline ? '#10B981' : '#94A3B8',
                    fontSize: '12px',
                    fontWeight: 600
                  }}
                >
                  <span
                    style={{
                      width: '8px',
                      height: '8px',
                      borderRadius: '50%',
                      backgroundColor: isPartnerOnline ? '#10B981' : '#94A3B8'
                    }}
                  />
                  {isPartnerOnline ? 'Online' : 'Offline'}
                </div>
                <div style={{ fontSize: '13px', color: '#94A3B8', marginTop: '10px' }}>
                  Hey there! I am using Horizon Chat.
                </div>
              </div>

              {/* Repository Tabs */}
              <div>
                <div style={{ fontSize: '14px', fontWeight: 700, color: '#F8FAFC', marginBottom: '10px' }}>
                  Shared Repository
                </div>
                <div
                  style={{
                    display: 'flex',
                    borderRadius: '8px',
                    backgroundColor: '#0F172A',
                    padding: '3px',
                    marginBottom: '12px'
                  }}
                >
                  {['media', 'docs', 'links'].map((tab) => (
                    <button
                      key={tab}
                      onClick={() => setActiveProfileTab(tab)}
                      style={{
                        flex: 1,
                        padding: '8px',
                        border: 'none',
                        borderRadius: '6px',
                        backgroundColor: activeProfileTab === tab ? '#F59E0B' : 'transparent',
                        color: activeProfileTab === tab ? '#000' : '#94A3B8',
                        fontWeight: 700,
                        fontSize: '12px',
                        cursor: 'pointer',
                        textTransform: 'capitalize',
                        transition: 'all 0.2s'
                      }}
                    >
                      {tab}
                    </button>
                  ))}
                </div>

                {/* Tab Content */}
                {activeProfileTab === 'media' && (
                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: '6px' }}>
                    {messages.filter(m => m.attachmentType === 'IMAGE' || m.attachmentType === 'VIDEO').length === 0 ? (
                      <div style={{ gridColumn: 'span 3', textAlign: 'center', padding: '20px', color: '#94A3B8', fontSize: '13px' }}>
                        No shared photos or videos yet
                      </div>
                    ) : (
                      messages.filter(m => m.attachmentType === 'IMAGE' || m.attachmentType === 'VIDEO').map(m => (
                        <div
                          key={m.id}
                          onClick={() => {
                            setShowProfileModal(false);
                            setLightboxMedia({
                              type: m.attachmentType,
                              url: m.attachmentUrl || m.thumbnailBlur,
                              title: `${m.attachmentType === 'VIDEO' ? 'Video' : 'Photo'} from @${m.senderId === user.id ? 'You' : partner.username}`,
                              subtitle: formatMessageTime(m.createdAt),
                              caption: m.text
                            });
                          }}
                          style={{
                            aspectRatio: '1',
                            borderRadius: '8px',
                            overflow: 'hidden',
                            backgroundColor: '#0F172A',
                            cursor: 'pointer',
                            position: 'relative'
                          }}
                        >
                          {m.attachmentType === 'VIDEO' ? (
                            <div style={{ width: '100%', height: '100%', display: 'flex', alignItems: 'center', justifyContent: 'center', background: '#000' }}>
                              <Film size={24} color="#F59E0B" />
                            </div>
                          ) : (
                            <img
                              src={m.attachmentUrl || m.thumbnailBlur}
                              alt="media thumbnail"
                              onError={() => handleImageError(m.attachmentUrl || m.id)}
                              style={{ width: '100%', height: '100%', objectFit: 'cover' }}
                            />
                          )}
                        </div>
                      ))
                    )}
                  </div>
                )}

                {activeProfileTab === 'docs' && (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                    {messages.filter(m => m.attachmentType === 'DOCUMENT').length === 0 ? (
                      <div style={{ textAlign: 'center', padding: '20px', color: '#94A3B8', fontSize: '13px' }}>
                        No shared documents yet
                      </div>
                    ) : (
                      messages.filter(m => m.attachmentType === 'DOCUMENT').map(m => (
                        <div
                          key={m.id}
                          onClick={() => {
                            if (m.attachmentUrl) window.open(m.attachmentUrl, '_blank');
                          }}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            gap: '10px',
                            padding: '10px 12px',
                            borderRadius: '8px',
                            backgroundColor: '#0F172A',
                            cursor: 'pointer'
                          }}
                        >
                          <FileText size={20} color="#F59E0B" />
                          <div style={{ flex: 1, minWidth: 0 }}>
                            <div style={{ fontSize: '13px', color: '#F8FAFC', fontWeight: 600, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                              {m.text || 'Document.pdf'}
                            </div>
                            <div style={{ fontSize: '11px', color: '#94A3B8' }}>
                              {formatFileSize(m.fileSizeBytes)}
                            </div>
                          </div>
                          <Download size={16} color="#94A3B8" />
                        </div>
                      ))
                    )}
                  </div>
                )}

                {activeProfileTab === 'links' && (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                    {messages.filter(m => /https?:\/\/[^\s]+/.test(m.text || '')).length === 0 ? (
                      <div style={{ textAlign: 'center', padding: '20px', color: '#94A3B8', fontSize: '13px' }}>
                        No shared links found in conversation
                      </div>
                    ) : (
                      messages.filter(m => /https?:\/\/[^\s]+/.test(m.text || '')).map(m => {
                        const match = (m.text || '').match(/https?:\/\/[^\s]+/);
                        const url = match ? match[0] : '';
                        return (
                          <a
                            key={m.id}
                            href={url}
                            target="_blank"
                            rel="noopener noreferrer"
                            style={{
                              display: 'flex',
                              alignItems: 'center',
                              gap: '10px',
                              padding: '10px 12px',
                              borderRadius: '8px',
                              backgroundColor: '#0F172A',
                              color: '#38BDF8',
                              textDecoration: 'none',
                              fontSize: '13px',
                              overflow: 'hidden'
                            }}
                          >
                            <ExternalLink size={16} style={{ flexShrink: 0 }} />
                            <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                              {url}
                            </span>
                          </a>
                        );
                      })
                    )}
                  </div>
                )}
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
