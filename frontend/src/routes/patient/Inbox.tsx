import { Link as RouterLink } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Stack, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { Inbox as InboxData } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Empty, ErrorNote, Loading, PageHeader, Row, Rows } from '../../components/ui';
import { whenIst } from '../../time/ist';
import { tokens } from '../../theme';

const OPEN: [string, string][] = [
  ['/inbox/offers/', 'See the offer'], ['/inbox/proposals/', 'See the new time'], ['/visits/', 'View visit'],
  ['/admin/patients/', 'See the patient'], ['/admin/cases', 'See the visits'], ['/admin/vacancies', 'See freed times'], ['/admin/ops', 'See operations'],
];

/** /inbox (F37): the private simulated inbox. Nothing here leaves the system. */
export function Inbox() {
  const inbox = useQuery({ queryKey: ['inbox'], queryFn: () => api<InboxData>('/inbox') });
  const read = useAction({ invalidate: [['inbox']] });
  return (
    <>
      <PageHeader title="Inbox" actions={!!inbox.data?.unreadCount &&
        <Button variant="text" onClick={() => read.mutate({ path: '/inbox/read-all' })}>Mark all as read</Button>} />
      {inbox.isLoading && <Loading />}
      <ErrorNote error={inbox.error ?? read.error} onRetry={() => inbox.refetch()} />
      {inbox.data?.items.length === 0 && <Empty title="No messages yet">Confirmations, reminders and offers arrive here.</Empty>}
      {!!inbox.data?.items.length && (
        <Rows>
          {inbox.data.items.map((m) => (
            <Row key={m.id} sx={{ py: 3.5, alignItems: 'flex-start', columnGap: 3 }}>
              <Box component="span" role="img" aria-label={m.read ? 'Read' : 'Unread'} sx={{ width: 9, height: 9, borderRadius: '50%', mt: 1.25, bgcolor: m.read ? 'transparent' : tokens.rose }} />
              <Box sx={{ flex: '1 1 320px' }}>
                <Typography variant="h3" component="h2">{m.title}</Typography>
                <Typography color="textSecondary" sx={{ mt: 0.5, maxWidth: '62ch', whiteSpace: 'pre-line' }}>{m.body}</Typography>
                <Typography variant="body2" color="textSecondary" sx={{ mt: 1 }}>{whenIst(m.createdAt)}</Typography>
              </Box>
              <Stack direction="row" sx={{ columnGap: 3, alignItems: 'center', flexWrap: 'wrap' }}>
                {m.linkPath && (
                  <Button component={RouterLink} to={m.linkPath} variant="outlined" size="small"
                    onClick={() => !m.read && read.mutate({ path: `/inbox/${m.id}/read` })}>
                    {OPEN.find(([p]) => m.linkPath!.startsWith(p))?.[1] ?? 'Open'}
                  </Button>
                )}
                {!m.read && <Button variant="text" onClick={() => read.mutate({ path: `/inbox/${m.id}/read` })}>Mark as read</Button>}
              </Stack>
            </Row>
          ))}
        </Rows>
      )}
    </>
  );
}
