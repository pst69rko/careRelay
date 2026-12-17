import { useQuery } from '@tanstack/react-query';
import { Link as RouterLink } from 'react-router';
import { Badge, Box, Button, Paper, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Inbox as InboxData } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

/** /inbox (F37): the private simulated inbox. Nothing here leaves the system. */
export function Inbox() {
  const inbox = useQuery({ queryKey: ['inbox'], queryFn: () => api<InboxData>('/inbox') });
  const read = useAction({ invalidate: [['inbox']] });
  return (
    <>
      <PageHeader title="Inbox" intro="Simulated messages: confirmations, reminders, offers and changes. Nothing is sent outside CareRelay."
        actions={inbox.data && inbox.data.unreadCount > 0 &&
          <Button onClick={() => read.mutate({ path: '/inbox/read-all' })}>Mark all as read</Button>} />
      {inbox.isLoading && <Loading />}
      <ErrorNote error={inbox.error} onRetry={() => inbox.refetch()} />
      {inbox.data?.items.length === 0 && <Empty title="No messages yet" />}
      <Stack sx={{ gap: 1 }}>
        {inbox.data?.items.map((m) => (
          <Paper key={m.id} sx={{ p: 2.5, borderLeft: `4px solid ${m.read ? tokens.line : tokens.hot}` }}>
            <Stack direction="row" sx={{ justifyContent: 'space-between', gap: 2, flexWrap: 'wrap' }}>
              <Box sx={{ flex: '1 1 380px' }}>
                <Badge color="secondary" variant="dot" invisible={m.read}>
                  <Typography sx={{ fontWeight: 800 }}>{m.title}</Typography>
                </Badge>
                <Typography color="text.secondary" sx={{ mt: 0.5, whiteSpace: 'pre-line' }}>{m.body}</Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>{whenIst(m.createdAt)}</Typography>
              </Box>
              <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                {m.linkPath && <Button component={RouterLink} to={m.linkPath} variant="outlined"
                  onClick={() => !m.read && read.mutate({ path: `/inbox/${m.id}/read` })}>Open</Button>}
                {!m.read && <Button onClick={() => read.mutate({ path: `/inbox/${m.id}/read` })}>Mark read</Button>}
              </Stack>
            </Stack>
          </Paper>
        ))}
      </Stack>
    </>
  );
}
