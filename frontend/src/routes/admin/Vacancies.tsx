import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Paper, Stack, Tab, Tabs, Table, TableBody, TableCell, TableHead, TableRow } from '@mui/material';
import { api } from '../../api/client';
import type { Vacancy } from '../../api/types';
import { useAction } from '../../api/useAction';
import { Countdown, Empty, ErrorNote, Loading, PageHeader, StatusChip, humanize } from '../../components/ui';
import { slotLabel, timeIst } from '../../time/ist';

/** /admin/vacancies (F26, A-01): freed times. REVIEW times (freed by a move) wait for staff before going anywhere. */
export function Vacancies() {
  const [status, setStatus] = useState('REVIEW');
  const list = useQuery({ queryKey: ['vacancies', status], queryFn: () => api<{ items: Vacancy[] }>(`/admin/vacancies?status=${status}`) });
  const release = useAction({ invalidate: [['vacancies'], ['board']] });
  return (
    <>
      <PageHeader title="Openings" intro="A time freed by a move waits here for review (30 minutes, then it is published automatically). Send it to the waiting list or publish it." />
      <Tabs value={status} onChange={(_, v) => setStatus(v)} sx={{ mb: 2 }}>
        {['REVIEW', 'RECOVERY', 'PUBLIC', 'FILLED', 'UNFILLED'].map((s) => <Tab key={s} value={s} label={humanize(s)} />)}
      </Tabs>
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error ?? release.error} />
      {list.data?.items.length === 0 && <Empty title="No openings in this state" />}
      {!!list.data?.items.length && (
        <Paper>
          <Table>
            <TableHead><TableRow><TableCell>Time</TableCell><TableCell>Doctor</TableCell><TableCell>Cause</TableCell>
              <TableCell>Offers</TableCell><TableCell>State</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {list.data.items.map((v) => (
                <TableRow key={v.id}>
                  <TableCell>{slotLabel(v.startAt, v.endAt)}</TableCell>
                  <TableCell>{v.doctorName}</TableCell>
                  <TableCell>{humanize(v.cause)}{v.sourcePatientAlias && ` (${v.sourcePatientAlias})`}</TableCell>
                  <TableCell>
                    {v.offersMade}
                    {v.pendingOfferPatientAlias && ` · now ${v.pendingOfferPatientAlias} until ${timeIst(v.pendingOfferExpiresAt!)}`}
                  </TableCell>
                  <TableCell><StatusChip status={v.status} />{v.filledChannel && ` via ${humanize(v.filledChannel)}`}</TableCell>
                  <TableCell>
                    {v.status === 'REVIEW' && (
                      <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}>
                        {v.reviewDueAt && <Countdown until={v.reviewDueAt} label="Auto-publish in" />}
                        <Button size="small" variant="contained" onClick={() => release.mutate({ path: `/admin/vacancies/${v.id}/release`, json: { target: 'WAITLIST' } })}>To waiting list</Button>
                        <Button size="small" onClick={() => release.mutate({ path: `/admin/vacancies/${v.id}/release`, json: { target: 'PUBLIC' } })}>Publish now</Button>
                      </Stack>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Paper>
      )}
    </>
  );
}
