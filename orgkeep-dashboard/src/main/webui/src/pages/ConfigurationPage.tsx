import { Stack, Tabs, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useSearchParams } from 'react-router';
import ApplicationsTab from './configuration/ApplicationsTab';
import EmailServerTab from './configuration/EmailServerTab';
import LoginTab from './configuration/LoginTab';
import OrgkeepApiTab from './configuration/OrgkeepApiTab';
import TokensTab from './configuration/TokensTab';

// The tabs of the page. The selected one is in the URL (?tab=tokens), like the tabs of an organisation.
const TABS = ['applications', 'tokens', 'login', 'email', 'api'] as const;
type Tab = (typeof TABS)[number];

// Any other value of ?tab (or none) gives the default tab
function toTab(value: string | null): Tab {
  return TABS.find((tab) => tab === value) ?? 'applications';
}

// The settings of the realm (realm owner), one tab per subject. No data is loaded here: only the selected tab is
// mounted (keepMounted={false}), and each tab loads its own data, with its own loader and error.
export default function ConfigurationPage() {
  const { t } = useTranslation();
  const [searchParams, setSearchParams] = useSearchParams();
  const tab = toTab(searchParams.get('tab'));

  function changeTab(value: string | null) {
    // the applications tab is the default: no "?tab=applications" in the URL
    const next = toTab(value);
    setSearchParams(next === 'applications' ? {} : { tab: next });
  }

  return (
    <Stack maw={1100}>
      <div>
        <Title order={2}>{t('configuration.title')}</Title>
        <Text c="dimmed">{t('configuration.subtitle')}</Text>
      </div>

      <Tabs value={tab} onChange={changeTab} keepMounted={false}>
        <Tabs.List>
          <Tabs.Tab value="applications">{t('configuration.tabs.applications')}</Tabs.Tab>
          <Tabs.Tab value="tokens">{t('configuration.tabs.tokens')}</Tabs.Tab>
          <Tabs.Tab value="login">{t('configuration.tabs.login')}</Tabs.Tab>
          <Tabs.Tab value="email">{t('configuration.tabs.email')}</Tabs.Tab>
          <Tabs.Tab value="api">{t('configuration.tabs.api')}</Tabs.Tab>
        </Tabs.List>

        <Tabs.Panel value="applications" pt="md">
          <ApplicationsTab />
        </Tabs.Panel>
        <Tabs.Panel value="tokens" pt="md">
          <TokensTab />
        </Tabs.Panel>
        <Tabs.Panel value="login" pt="md">
          <LoginTab />
        </Tabs.Panel>
        <Tabs.Panel value="email" pt="md">
          <EmailServerTab />
        </Tabs.Panel>
        <Tabs.Panel value="api" pt="md">
          <OrgkeepApiTab />
        </Tabs.Panel>
      </Tabs>
    </Stack>
  );
}
