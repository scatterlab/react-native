/**
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 *
 * @flow strict-local
 * @format
 */

const mockSetInterceptEnabled = jest.fn();

jest.mock(
  '../../../src/private/specs_DEPRECATED/modules/NativeDeviceEventManager',
  () => ({
    __esModule: true,
    default: {
      invokeDefaultBackPressHandler: jest.fn(),
      setInterceptEnabled: mockSetInterceptEnabled,
    },
  }),
);

const BackHandler = require('../BackHandler.android').default;

describe('BackHandler intercept', () => {
  beforeEach(() => {
    mockSetInterceptEnabled.mockClear();
  });

  it('enables intercept on the first listener and disables it after the last', () => {
    const first = BackHandler.addEventListener('hardwareBackPress', () => true);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true]]);

    const second = BackHandler.addEventListener('hardwareBackPress', () => true);
    first.remove();
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true]]);

    second.remove();
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true], [false]]);
  });

  it('ignores duplicate adds and repeated removes', () => {
    const handler = () => true;
    const a = BackHandler.addEventListener('hardwareBackPress', handler);
    const b = BackHandler.addEventListener('hardwareBackPress', handler);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true]]);

    a.remove();
    b.remove();
    a.remove();
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true], [false]]);
  });
});
