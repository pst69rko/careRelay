import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { PlatformClinic } from '../../api/types';
import { useAction } from '../../api/useAction';
import { say } from '../../components/toast';
import { ConfirmPopup, ErrorNote, Loading, PageHeader, Row, Rows, Status } from '../../components/ui';
import { KIND } from '../../words';

const count = (n: number, one: string) => `${n} ${n === 1 ? one : one + 's'}`;

/** /platform/clinics: who is on CareRelay. Numbers only; the platform never sees patients. */
export function Clinics() {
  const list = useQuery({ queryKey: ['clinics'], queryFn: () => api<PlatformClinic[]>('/platform/clinics') });
  const [stopping, setStopping] = useState<PlatformClinic | null>(null);
  const act = useAction({ invalidate: [['clinics']], onSuccess: () => setStopping(null) });
  const change = (c: PlatformClinic, to: 'suspend' | 'resume') => act.mutate({ path: `/platform/clinics/${c.id}/${to}` },
    { onSuccess: () => say(to === 'suspend' ? `${c.name} is suspended.` : `${c.name} is active again.`) });
  return (
    <>
      <PageHeader title="Clinics" />
      {list.isLoading && <Loading />}
      <ErrorNote error={list.error ?? act.error} />
      <Rows label="Clinics">
        {list.data?.map((c) => (
          <Row key={c.id}>
            <Box sx={{ flex: '1 1 300px' }}>
              <Typography variant="h2" sx={{ fontSize: 23 }}>{c.name}</Typography>
              <Typography color="textSecondary">{[KIND[c.kind], c.city, c.registrationNumber].filter(Boolean).join(', ')}</Typography>
            </Box>
            <Typography color="textSecondary" sx={{ flex: '0 1 260px' }}>{count(c.doctors, 'doctor')}, {count(c.visitsThisMonth, 'visit')} this month</Typography>
            <Box sx={{ width: 110 }}><Status word={c.status === 'ACTIVE' ? ['Active', 'on'] : ['Suspended', 'warn']} /></Box>
            <Box sx={{ width: 90 }}>{c.status === 'ACTIVE'
              ? <Button variant="text" color="error" aria-label={`Suspend ${c.name}`} onClick={() => setStopping(c)}>Suspend</Button>
              : <Button variant="text" aria-label={`Resume ${c.name}`} onClick={() => change(c, 'resume')}>Resume</Button>}</Box>
          </Row>
        ))}
      </Rows>
      {stopping && (
        <ConfirmPopup title={`Suspend ${stopping.name}?`} confirmLabel="Suspend clinic" keepLabel="Keep it active" busy={act.isPending} onClose={() => setStopping(null)} onConfirm={() => change(stopping, 'suspend')}>
          <Typography color="textSecondary">Its staff are signed out at once, it leaves the search, and patients get no messages, not even reminders. Nothing is deleted, and you can resume it.</Typography>
        </ConfirmPopup>
      )}
    </>
  );
}
