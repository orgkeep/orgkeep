import { Code, Group, Table, Text } from '@mantine/core';
import CopyValue from './CopyValue';

// A read only table of "label, value" rows, for the values a developer pastes into their configuration:
// each value is shown in a code block with a copy button next to it
export default function CopyValueTable({ rows }: { rows: { label: string; value: string }[] }) {
  return (
    <Table>
      <Table.Tbody>
        {rows.map((row) => (
          <Table.Tr key={row.label}>
            <Table.Td w={180}>
              <Text size="sm" c="dimmed">
                {row.label}
              </Text>
            </Table.Td>
            <Table.Td>
              <Group gap="xs" wrap="nowrap">
                <Code>{row.value}</Code>
                <CopyValue value={row.value} />
              </Group>
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}
