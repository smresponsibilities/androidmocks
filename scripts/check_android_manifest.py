#!/usr/bin/env python3
"""Audit the Android manifest for the offline app's minimum privacy contract."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ANDROID = '{http://schemas.android.com/apk/res/android}'


def check(path):
    errors = []
    try:
        root = ET.parse(path).getroot()
    except (OSError, ET.ParseError) as exc:
        return [f'cannot read Android manifest: {exc}']
    if root.tag != 'manifest':
        return ['manifest root element is missing']

    permissions = [node.get(ANDROID + 'name', '') for node in root.findall('uses-permission')]
    if 'android.permission.INTERNET' in permissions:
        errors.append('INTERNET permission is not allowed for the offline core flow')
    forbidden = {'android.permission.READ_EXTERNAL_STORAGE', 'android.permission.WRITE_EXTERNAL_STORAGE',
                 'android.permission.MANAGE_EXTERNAL_STORAGE'}
    if forbidden.intersection(permissions):
        errors.append('broad shared-storage permission is not allowed; use Android Photo Picker')

    application = root.find('application')
    if application is None:
        return errors + ['application element is missing']
    if application.get(ANDROID + 'allowBackup') != 'false':
        errors.append('application must disable backup until project data is explicitly reviewed')

    launchers = []
    for activity in list(application.findall('activity')) + list(application.findall('activity-alias')):
        has_launcher = False
        for intent_filter in activity.findall('intent-filter'):
            actions = {item.get(ANDROID + 'name') for item in intent_filter.findall('action')}
            categories = {item.get(ANDROID + 'name') for item in intent_filter.findall('category')}
            has_launcher = has_launcher or (
                'android.intent.action.MAIN' in actions
                and 'android.intent.category.LAUNCHER' in categories
            )
        if has_launcher:
            launchers.append(activity)
    if len(launchers) != 1:
        errors.append(f'expected one launcher activity, found {len(launchers)}')
    elif launchers[0].get(ANDROID + 'exported') != 'true':
        errors.append('launcher activity must declare android:exported="true"')
    return errors


if __name__ == '__main__':
    manifest = Path(sys.argv[1]) if len(sys.argv) > 1 else Path('app/src/main/AndroidManifest.xml')
    errors = check(manifest)
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        sys.exit(1)
    print('PASS: Android manifest has no network or broad storage permission and declares one exported launcher')
