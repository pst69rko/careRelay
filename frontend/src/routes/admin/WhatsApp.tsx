import { useEffect, useRef, useState } from 'react';
import { Link as RouterLink, NavLink, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Link, Stack, TextField, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Bubble, Chat, PatientSummary } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader } from '../../components/ui';
import { shortWhen } from '../../time/ist';
import { tokens } from '../../theme';
import { messageWord } from '../../words';
import { DeskTabs } from './DeskTabs';

const BUTTON: Record<string, string> = { ACCEPT: 'Yes, I can come', DECLINE: 'No, I cannot', CALL_ME: 'Call me' };

/**
 * /admin/whatsapp: what each patient was told and what they answered. In the simulation nothing leaves CareRelay, and
 * the patient's buttons can be tapped here, so the whole journey can be tried without a phone.
 */
export function WhatsApp() {
  const { patientId } = useParams();
  const chats = useQuery({ queryKey: ['chats'], queryFn: () => api<{ simulated: boolean; items: Chat[] }>('/admin/whatsapp/chats'), refetchInterval: 15_000 });
  const items = chats.data?.items ?? [];
  const open = patientId ?? items[0]?.patientId;
  return (
    <>
      <PageHeader tight title="Front desk" />
      <DeskTabs />
      {chats.isLoading && <Loading />}
      <ErrorNote error={chats.error} onRetry={() => chats.refetch()} />
      {chats.data?.simulated && (
        <Typography color="textSecondary" sx={{ mb: 4, maxWidth: '70ch' }}>
          This is a practice phone. Nothing is sent outside CareRelay, and you can answer as the patient would.
        </Typography>
      )}
      {chats.data && !open && <Empty title="No messages yet">Book a visit for a patient and their message appears here.</Empty>}
      {open && chats.data && (
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'minmax(0, 1fr)', md: '320px minmax(0, 1fr)' }, gap: { xs: 4, md: 8 }, alignItems: 'start' }}>
          <Box component="nav" aria-label="Chats" sx={{ maxHeight: { xs: 240, md: 680 }, overflowY: 'auto', borderTop: `1px solid ${tokens.line}` }}>
            {items.map((c) => (
              <Box key={c.patientId} component={NavLink} to={`/admin/whatsapp/${c.patientId}`} className={c.patientId === open ? 'active' : undefined}
                sx={{ display: 'block', color: tokens.ink, textDecoration: 'none', py: 2, px: 2, borderBottom: `1px solid ${tokens.line}`,
                  '&:hover': { bgcolor: tokens.celadon2 }, '&.active': { bgcolor: tokens.celadon2 }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: -2 } }}>
                <Typography sx={{ fontSize: 18 }}>{c.patientName}</Typography>
                <Typography variant="body2" color="textSecondary" noWrap>{c.lastText}</Typography>
              </Box>
            ))}
          </Box>
          <Phone key={open} patientId={open} chat={items.find((c) => c.patientId === open)} simulated={chats.data.simulated} />
        </Box>
      )}
    </>
  );
}

function Phone({ patientId, chat, simulated }: { patientId: string; chat?: Chat; simulated: boolean }) {
  const bubbles = useQuery({ queryKey: ['chat', patientId], queryFn: () => api<Bubble[]>(`/admin/whatsapp/chats/${patientId}`), refetchInterval: 5_000 });
  const record = useQuery({ queryKey: ['patients', 'one', patientId], enabled: !chat,
    queryFn: async () => (await api<{ patient: PatientSummary }>(`/patients/${patientId}/record`)).patient });
  const [text, setText] = useState('');
  const send = useAction({ invalidate: [['chat', patientId], ['chats'], ['board'], ['inbox']] });
  const end = useRef<HTMLDivElement>(null);
  const count = bubbles.data?.length;
  useEffect(() => { if (end.current) end.current.scrollTop = end.current.scrollHeight; }, [count]);
  const name = chat?.patientName ?? record.data?.alias ?? '';
  return (
    <Box component="section" aria-label={`Messages with ${name}`} sx={{ maxWidth: 480, width: '100%', mx: 'auto', bgcolor: tokens.paper, borderRadius: '32px', overflow: 'hidden',
      border: `1px solid ${tokens.line}` }}>
      <Box sx={{ bgcolor: tokens.pine, color: '#fff', px: 3, py: 2 }}>
        <Link component={RouterLink} to={`/admin/patients/${patientId}`} sx={{ color: '#fff', textDecorationColor: tokens.onPine, fontSize: 18 }}>{name}</Link>
        <Typography variant="body2" sx={{ color: tokens.onPine }}>{chat?.number ?? record.data?.whatsappNumber}{chat?.optedOut && ', asked to stop messages'}</Typography>
      </Box>
      <Stack ref={end} role="log" sx={{ gap: 2, p: 2.5, height: 460, overflowY: 'auto', bgcolor: tokens.celadon2 }}>
        <ErrorNote error={bubbles.error ?? send.error} />
        {bubbles.data?.length === 0 && <Typography color="textSecondary">Nothing sent to this patient yet.</Typography>}
        {bubbles.data?.map((b, i) => (
          <Box key={b.id ?? `in${i}`} sx={{ alignSelf: b.fromPatient ? 'flex-end' : 'flex-start', maxWidth: '86%' }}>
            <Box sx={{ bgcolor: b.fromPatient ? tokens.celadon : '#fff', borderRadius: '16px', px: 2, py: 1.5, overflowWrap: 'anywhere' }}>{b.text}</Box>
            {b.buttons.length > 0 && (
              <Stack direction="row" sx={{ gap: 1, mt: 1 }}>
                {b.buttons.map((x) => (
                  <Button key={x} variant="outlined" size="small" sx={{ flex: 1, bgcolor: b.answered === x ? tokens.celadon : '#fff' }}
                    disabled={!simulated || send.isPending || b.status === 'QUEUED' || b.status === 'FAILED' || b.status === 'SKIPPED'}
                    onClick={() => send.mutate({ path: `/admin/whatsapp/chats/${patientId}/tap`, json: { messageId: b.id, button: x } })}>{BUTTON[x]}</Button>
                ))}
              </Stack>
            )}
            <Typography variant="body2" color="textSecondary" sx={{ mt: 0.5, textAlign: b.fromPatient ? 'right' : 'left' }}>
              {shortWhen(b.at)}{b.status && `, ${messageWord(b.status)[0].toLowerCase()}`}{b.error && `. ${b.error}`}
            </Typography>
          </Box>
        ))}
      </Stack>
      {simulated && (
        <Stack component="form" direction="row" sx={{ p: 2, gap: 2, alignItems: 'end' }} onSubmit={(e) => { e.preventDefault();
          send.mutate({ path: `/admin/whatsapp/chats/${patientId}/text`, json: { text: text.trim() } }, { onSuccess: () => setText('') }); }}>
          <TextField fullWidth label="Write as the patient" value={text} onChange={(e) => setText(e.target.value)} slotProps={{ htmlInput: { maxLength: 500 } }} />
          <Button type="submit" variant="contained" size="small" disabled={!text.trim() || send.isPending}>Send</Button>
        </Stack>
      )}
    </Box>
  );
}
