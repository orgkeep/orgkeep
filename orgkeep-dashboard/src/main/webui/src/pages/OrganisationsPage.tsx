import { useState } from 'react';
import {
  Alert,
  Anchor,
  Badge,
  Button,
  Center,
  Group,
  Loader,
  Pagination,
  Select,
  Stack,
  Table,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useDebouncedValue, useDisclosure } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { useAccountLookup } from '../api/accounts';
import { PAGE_SIZE, useOrganisations } from '../api/organisations';
import { productKey, productOptions, splitProductKey, useProducts } from '../api/products';
import OrgOperationBadge from '../components/OrgOperationBadge';
import CreateOrganisationModal from './CreateOrganisationModal';
import { personName } from './personName';

// The organisations of the realm (realm owner): search, list, create.
export default function OrganisationsPage() {
  const { t } = useTranslation();
  // what the user types, updated on every key stroke
  const [search, setSearch] = useState('');
  // the same value, but only once the user stopped typing for 300 ms: one call to the backend per search,
  // not one per letter
  const [debouncedSearch] = useDebouncedValue(search.trim(), 300);
  // The product and attribute filters live in the URL (/organisations?catalog=prod&product=billing or
  // ?attributeKey=customer_id&attributeValue=C-42), not in a useState: a link from another page (the catalogs)
  // can open the list already filtered, and the filtered list survives a reload or the browser's back button.
  // useSearchParams reads and writes the query string, like @QueryParam but both ways.
  const [searchParams, setSearchParams] = useSearchParams();
  const catalog = searchParams.get('catalog') ?? '';
  const product = searchParams.get('product') ?? '';
  // the attribute filter: key and value, disabled while a name search is typed (the core refuses both together)
  const attributeKey = searchParams.get('attributeKey') ?? '';
  const attributeValue = searchParams.get('attributeValue') ?? '';
  const [debouncedAttributeKey] = useDebouncedValue(attributeKey.trim(), 300);
  const [debouncedAttributeValue] = useDebouncedValue(attributeValue.trim(), 300);
  const attributeFilterDisabled = search.trim() !== '';
  const { data: products } = useProducts();
  const [page, setPage] = useState(1);
  const { data: orgs, isPending, isFetching, error } = useOrganisations(
    {
      search: debouncedSearch,
      catalog,
      product,
      attributeKey: attributeFilterDisabled ? '' : debouncedAttributeKey,
      attributeValue: attributeFilterDisabled ? '' : debouncedAttributeValue,
    },
    page,
  );
  const [createOpened, { open: openCreate, close: closeCreate }] = useDisclosure();
  const navigate = useNavigate();
  const lookup = useAccountLookup();
  const [lookupValue, setLookupValue] = useState('');
  const totalPages = orgs ? Math.ceil(orgs.total / PAGE_SIZE) : 0;

  // Replace, not push: typing a filter should not fill the browser history with one entry per keystroke.
  function setFilterParam(name: string, value: string) {
    setSearchParams(
      (previous) => {
        const next = new URLSearchParams(previous);
        if (value) {
          next.set(name, value);
        } else {
          next.delete(name);
        }
        return next;
      },
      { replace: true },
    );
  }

  function changeAttributeKey(value: string) {
    setPage(1);
    setFilterParam('attributeKey', value);
  }

  function changeAttributeValue(value: string) {
    setPage(1);
    setFilterParam('attributeValue', value);
  }

  function submitLookup() {
    const accountId = lookupValue.trim();
    if (accountId === '') {
      return;
    }
    lookup.mutate(accountId, {
      onSuccess: (found) => {
        setLookupValue('');
        void navigate(
          found.serviceAccount
            ? `/organisations/${found.organisation}/service-accounts/${found.serviceAccount}`
            : `/organisations/${found.organisation}?tab=members`,
        );
      },
    });
  }

  function changeProduct(key: string | null) {
    setPage(1);
    // merges into the existing params (catalog/product can combine with the attribute filter): an empty filter
    // is removed from the URL rather than kept as "&catalog=&product="
    setSearchParams((previous) => {
      const next = new URLSearchParams(previous);
      next.delete('catalog');
      next.delete('product');
      if (key) {
        const { catalog, name } = splitProductKey(key);
        next.set('catalog', catalog);
        next.set('product', name);
      }
      return next;
    });
  }

  function changeSearch(value: string) {
    setPage(1);
    setSearch(value);
  }

  return (
    <Stack maw={1100}>
      <Group justify="space-between" align="flex-end">
        <div>
          <Title order={2}>{t('organisations.title')}</Title>
          <Text c="dimmed">{t('organisations.subtitle')}</Text>
        </div>
        <Button onClick={openCreate}>{t('organisations.new')}</Button>
      </Group>

      <Group>
        <TextInput
          placeholder={t('organisations.searchPlaceholder')}
          aria-label={t('organisations.searchLabel')}
          value={search}
          onChange={(event) => changeSearch(event.currentTarget.value)}
          // a small spinner while a new search is loading, the table keeps the previous result meanwhile
          rightSection={isFetching && !isPending ? <Loader size="xs" /> : null}
          w={360}
          maw="100%"
        />
        <Select
          placeholder={t('organisations.allProducts')}
          aria-label={t('organisations.productFilterLabel')}
          // {value, label} pairs grouped by catalog: the value "catalog/product" goes to the URL, the display name is shown
          data={productOptions(products ?? [])}
          value={catalog && product ? productKey(catalog, product) : null}
          onChange={changeProduct}
          // the small cross that empties the field: back to all products
          clearable
          w={220}
        />
        <TextInput
          placeholder={t('organisations.attributeFilter.keyPlaceholder')}
          aria-label={t('organisations.attributeFilter.keyLabel')}
          value={attributeKey}
          onChange={(event) => changeAttributeKey(event.currentTarget.value)}
          disabled={attributeFilterDisabled}
          w={160}
        />
        <TextInput
          placeholder={t('organisations.attributeFilter.valuePlaceholder')}
          aria-label={t('organisations.attributeFilter.valueLabel')}
          value={attributeValue}
          onChange={(event) => changeAttributeValue(event.currentTarget.value)}
          disabled={attributeFilterDisabled}
          w={160}
        />
        {orgs && <Text c="dimmed">{t('organisations.count', { count: orgs.total })}</Text>}
      </Group>

      <Group align="flex-end">
        <TextInput
          label={t('organisations.lookup.label')}
          placeholder={t('organisations.lookup.placeholder')}
          value={lookupValue}
          onChange={(event) => setLookupValue(event.currentTarget.value)}
          onKeyDown={(event) => event.key === 'Enter' && submitLookup()}
          w={240}
        />
        <Button variant="default" loading={lookup.isPending} onClick={submitLookup}>
          {t('organisations.lookup.button')}
        </Button>
      </Group>
      {lookup.error && (
        <Alert color="red" title={t('common.failed')}>
          {lookup.error.message}
        </Alert>
      )}

      {isPending && (
        <Center py="xl">
          <Loader />
        </Center>
      )}

      {error && (
        <Alert color="red" title={t('organisations.loadError')}>
          {error.message}
        </Alert>
      )}

      {orgs && orgs.items.length === 0 && (
        <Text c="dimmed">{debouncedSearch || catalog || product ? t('organisations.noMatch') : t('organisations.empty')}</Text>
      )}

      {orgs && orgs.items.length > 0 && (
        // scrolls horizontally on small screens instead of squeezing the columns
        <Table.ScrollContainer minWidth={800}>
          <Table highlightOnHover withTableBorder>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>{t('organisations.columns.name')}</Table.Th>
                <Table.Th>{t('organisations.columns.emailDomains')}</Table.Th>
                <Table.Th>{t('organisations.columns.owner')}</Table.Th>
                <Table.Th>{t('organisations.columns.seats')}</Table.Th>
                <Table.Th>{t('organisations.columns.products')}</Table.Th>
                <Table.Th>{t('organisations.columns.status')}</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {orgs.items.map((org) => (
                // key: lets React match the rows between two renders, like an id in a JPA collection
                <Table.Tr key={org.id}>
                  <Table.Td>
                    {/* component={Link}: Mantine draws the link, React Router opens the page without a reload */}
                    <Anchor component={Link} to={`/organisations/${org.name}`} ff="monospace" fw={500}>
                      {org.name}
                    </Anchor>
                  </Table.Td>
                  <Table.Td c="dimmed">{org.emailDomains.join(', ')}</Table.Td>
                  <Table.Td>
                    {org.owners.length === 0 ? (
                      <Text c="dimmed" size="sm">
                        {t('organisations.noOwner')}
                      </Text>
                    ) : (
                      org.owners.map((owner) => <div key={owner.id}>{personName(owner)}</div>)
                    )}
                  </Table.Td>
                  {/* "12 / 20" with a limit, just the count when the organisation has none */}
                  <Table.Td>{org.maxMembers === null ? org.memberCount : `${org.memberCount} / ${org.maxMembers}`}</Table.Td>
                  {/* a count, not the list: it opens the products tab of the org, with the quotas.
                      The "catalog/product" pairs are in the tooltip (title) */}
                  <Table.Td title={org.products.join(', ')}>
                    {org.products.length === 0 ? (
                      <Text c="dimmed" size="sm">
                        {t('organisations.noProducts')}
                      </Text>
                    ) : (
                      <Anchor component={Link} to={`/organisations/${org.name}?tab=products`} size="sm">
                        {t('organisations.productCount', { count: org.products.length })}
                      </Anchor>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Badge color={org.enabled ? 'green' : 'gray'} variant="light">
                      {org.enabled ? t('organisations.status.active') : t('organisations.status.disabled')}
                    </Badge>{' '}
                    {/* a background job in progress (or stopped) on this org */}
                    <OrgOperationBadge operation={org.operation} />
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}

      {totalPages > 1 && (
        <Group justify="center">
          <Pagination value={page} onChange={setPage} total={totalPages} />
        </Group>
      )}

      <CreateOrganisationModal opened={createOpened} onClose={closeCreate} />
    </Stack>
  );
}
