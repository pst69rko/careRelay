import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import type { Board, WalkIn } from '../../api/types';
import { SectionTabs } from '../../components/ui';
import { todayIst } from '../../time/ist';

/** Everything that waits for the front desk is behind one of these. */
export function DeskTabs() {
  const today = todayIst();
  const queue = useQuery({ queryKey: ['walkins'], queryFn: () => api<{ items: WalkIn[] }>('/admin/walkins') });
  const board = useQuery({ queryKey: ['board', today], queryFn: () => api<Board>(`/admin/board?date=${today}`) });
  return <SectionTabs items={[
    { to: '/admin/board', label: 'Today' },
    { to: '/admin/walkins', label: 'Walk-ins', count: queue.data?.items.filter((w) => w.status === 'WAITING').length },
    { to: '/admin/tasks', label: 'Calls', count: board.data?.openTasks },
    { to: '/admin/cases', label: 'To rebook', count: board.data?.openCases },
    { to: '/admin/whatsapp', label: 'WhatsApp' },
  ]} />;
}
