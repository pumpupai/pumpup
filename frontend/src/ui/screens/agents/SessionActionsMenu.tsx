import { ActionIcon, Menu } from "@mantine/core";
import { CircleStop, EllipsisVertical, Play, Trash2 } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { RunDetail } from "@/rpc/types";
import { openResumeRun, openStopRun } from "./RunReasonForm";

type Props = DependenciesOf<ApplicationGraph, "useSessionActionsViewModel"> & { detail: RunDetail };

export const SessionActionsMenu = injectComponent(InternalSessionActionsMenu, ApplicationGraph);

/// `...` menu in the run header — stop a live run or resume a halted one, and (owner-only, below a
/// divider) delete the run. Hidden when there's nothing the reader can do.
function InternalSessionActionsMenu(p: Props) {
  const vm = p.useSessionActionsViewModel(p.detail);
  if (!vm.hasActions) {
    return null;
  }
  return (
    <Menu position="bottom-end" shadow="md" width={210}>
      <Menu.Target>
        <ActionIcon aria-label="Run actions" color="gray" variant="subtle">
          <EllipsisVertical size={18} strokeWidth={1.5} />
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        {vm.canStop && (
          <Menu.Item leftSection={<CircleStop size={16} strokeWidth={1.5} />} onClick={() => openStopRun(p.detail)}>
            Stop run
          </Menu.Item>
        )}
        {vm.canResume && (
          <Menu.Item leftSection={<Play size={16} strokeWidth={1.5} />} onClick={() => openResumeRun(p.detail)}>
            Resume run
          </Menu.Item>
        )}
        {vm.isOwner && (
          <>
            {(vm.canStop || vm.canResume) && <Menu.Divider />}
            <Menu.Item color="red" leftSection={<Trash2 size={16} strokeWidth={1.5} />} onClick={vm.confirmDelete}>
              Delete run
            </Menu.Item>
          </>
        )}
      </Menu.Dropdown>
    </Menu>
  );
}
