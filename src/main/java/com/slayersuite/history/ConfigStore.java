package com.slayersuite.history;

import com.slayersuite.SlayerSuiteConfig;
import java.util.Collections;
import java.util.List;
import net.runelite.client.config.ConfigManager;

/** The plugin's values on the client's RuneScape profiles. */
final class ConfigStore implements ProfileStore
{
	private final ConfigManager configManager;

	ConfigStore(ConfigManager configManager)
	{
		this.configManager = configManager;
	}

	@Override
	public String profile()
	{
		return configManager.getRSProfileKey();
	}

	@Override
	public String get(String profile, String key)
	{
		// without a profile the client would read the plugin's own settings instead
		return profile == null ? null : configManager.getConfiguration(SlayerSuiteConfig.GROUP, profile, key);
	}

	@Override
	public void set(String profile, String key, String value)
	{
		if (profile != null)
		{
			configManager.setConfiguration(SlayerSuiteConfig.GROUP, profile, key, value);
		}
	}

	@Override
	public List<String> keys(String profile, String prefix)
	{
		List<String> keys = profile == null ? null : configManager.getRSProfileConfigurationKeys(SlayerSuiteConfig.GROUP, profile, prefix);
		return keys == null ? Collections.emptyList() : keys;
	}
}
