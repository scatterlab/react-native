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
const mockInvokeDefaultBackPressHandler = jest.fn();

jest.mock(
  '../../../src/private/specs_DEPRECATED/modules/NativeDeviceEventManager',
  () => ({
    __esModule: true,
    default: {
      invokeDefaultBackPressHandler: mockInvokeDefaultBackPressHandler,
      setInterceptEnabled: mockSetInterceptEnabled,
    },
  }),
);

const BackHandler = require('../BackHandler.android').default;
const RCTDeviceEventEmitter =
  require('../../EventEmitter/RCTDeviceEventEmitter').default;

function pressBack() {
  RCTDeviceEventEmitter.emit('hardwareBackPress', {timeStamp: 0});
}

describe('BackHandler intercept', () => {
  beforeEach(() => {
    mockSetInterceptEnabled.mockClear();
    mockInvokeDefaultBackPressHandler.mockClear();
  });

  it('enables intercept on the first listener and disables it after the last', () => {
    const first = BackHandler.addEventListener('hardwareBackPress', () => true);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true]]);

    const second = BackHandler.addEventListener(
      'hardwareBackPress',
      () => true,
    );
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

  it('counts only enabled subscriptions toward intercept', () => {
    const a = BackHandler.addEventListener('hardwareBackPress', () => true);
    const b = BackHandler.addEventListener('hardwareBackPress', () => true);
    a.setEnabled(false);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true]]);

    b.setEnabled(false);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([[true], [false]]);

    a.setEnabled(true);
    expect(mockSetInterceptEnabled.mock.calls).toEqual([
      [true],
      [false],
      [true],
    ]);

    a.remove();
    expect(mockSetInterceptEnabled.mock.calls).toEqual([
      [true],
      [false],
      [true],
      [false],
    ]);
    b.remove();
    expect(mockSetInterceptEnabled.mock.calls.length).toBe(4);
  });

  it('skips disabled subscriptions and keeps their order when re-enabled', () => {
    const calls: Array<string> = [];
    const bottom = BackHandler.addEventListener('hardwareBackPress', () => {
      calls.push('bottom');
      return true;
    });
    const top = BackHandler.addEventListener('hardwareBackPress', () => {
      calls.push('top');
      return true;
    });

    top.setEnabled(false);
    pressBack();
    expect(calls).toEqual(['bottom']);

    top.setEnabled(true);
    pressBack();
    expect(calls).toEqual(['bottom', 'top']);

    top.setEnabled(false);
    bottom.setEnabled(false);
    pressBack();
    expect(calls).toEqual(['bottom', 'top']);
    expect(mockInvokeDefaultBackPressHandler).toHaveBeenCalledTimes(1);

    top.remove();
    bottom.remove();
  });
});
