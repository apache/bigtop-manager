/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Antd from 'ant-design-vue'
import { updateHost } from '@/api/host'
import { uploadFile } from '@/api/upload-file'
import CreateHost from '@/features/create-host/index.vue'
import cluster from '@/locales/en_US/cluster'
import common from '@/locales/en_US/common'
import host from '@/locales/en_US/host'
import { i18nPlugins } from '../test-util'

vi.mock('@/api/host', () => ({ updateHost: vi.fn() }))
vi.mock('@/api/upload-file', () => ({ uploadFile: vi.fn() }))
vi.mock('@/store/cluster', () => ({ useClusterStore: () => ({ clusterMap: {} }) }))

const existingHost = {
  id: 1,
  hostname: 'test-host',
  sshUser: 'test-user',
  authType: 1,
  desc: 'Host description',
  sshPort: 22,
  grpcPort: 8835
}

const openHostEditor = async (hostConfig = existingHost) => {
  const wrapper = mount(CreateHost, {
    props: { apiEditCaller: true, currentHosts: [] },
    global: {
      plugins: [Antd, i18nPlugins({ en: { cluster, common, host } })],
      stubs: {
        ParsedPreview: true,
        AModal: {
          props: ['open', 'okButtonProps'],
          emits: ['ok', 'cancel'],
          template: `
            <div v-if="open">
              <slot />
              <button data-test="save-host" :disabled="okButtonProps.disabled" @click="$emit('ok')">Save</button>
              <button data-test="cancel-host" @click="$emit('cancel')">Cancel</button>
            </div>
          `
        }
      }
    }
  })

  await wrapper.vm.handleOpen('EDIT', hostConfig)
  return wrapper
}

const pendingUpload = () => {
  let resolve!: (filename: string) => void
  const promise = new Promise<string>((resolveUpload) => {
    resolve = resolveUpload
  })
  return { promise, resolve }
}

const selectKeyFile = async (wrapper: Awaited<ReturnType<typeof openHostEditor>>, name: string) => {
  const input = wrapper.get('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [new File(['test key'], name, { type: 'text/plain' })] })
  await input.trigger('change')
  await flushPromises()
}

describe('Editing a stored host', () => {
  beforeEach(() => {
    vi.mocked(updateHost).mockReset()
    vi.mocked(updateHost).mockResolvedValue(existingHost)
    vi.mocked(uploadFile).mockReset()
  })

  it('sends only the changed description when leaving the ports and credentials alone', async () => {
    const wrapper = await openHostEditor()

    expect(wrapper.find('input[type="password"]').exists()).toBe(false)
    await wrapper.get('textarea').setValue('Updated description')
    await wrapper.get('[data-test="save-host"]').trigger('click')
    await flushPromises()

    expect(updateHost).toHaveBeenCalledWith({ id: 1, desc: 'Updated description' })
    wrapper.unmount()
  })

  it.each([
    { field: 'sshPort', placeholder: host.default_ssh_port, value: '2222' },
    { field: 'grpcPort', placeholder: host.default_grpc_port, value: '8836' }
  ])('sends only the changed $field', async ({ field, placeholder, value }) => {
    const wrapper = await openHostEditor()
    await wrapper.get(`input[placeholder="${placeholder}"]`).setValue(value)
    await wrapper.get('[data-test="save-host"]').trigger('click')
    await flushPromises()

    expect(updateHost).toHaveBeenCalledWith({ id: 1, [field]: value })
    wrapper.unmount()
  })

  it('omits a port reverted to its original value', async () => {
    const wrapper = await openHostEditor()
    const sshPort = wrapper.get(`input[placeholder="${host.default_ssh_port}"]`)
    await sshPort.setValue('2222')
    await sshPort.setValue(String(existingHost.sshPort))
    await wrapper.get('textarea').setValue('Updated description')
    await wrapper.get('[data-test="save-host"]').trigger('click')
    await flushPromises()

    expect(updateHost).toHaveBeenCalledWith({ id: 1, desc: 'Updated description' })
    wrapper.unmount()
  })

  it('sends a new password only when replacing credentials', async () => {
    const wrapper = await openHostEditor()
    await wrapper.get('input[type="checkbox"]').setValue(true)

    const [password, confirmation] = wrapper.findAll('input[type="password"]')
    await password.setValue('new-test-password')
    await confirmation.setValue('new-test-password')
    await wrapper.get('[data-test="save-host"]').trigger('click')
    await flushPromises()

    expect(updateHost).toHaveBeenCalledWith(
      expect.objectContaining({ id: 1, authType: '1', sshPassword: 'new-test-password' })
    )
    wrapper.unmount()
  })

  it('blocks saving until the latest upload completes and keeps that key when an older upload finishes later', async () => {
    const first = pendingUpload()
    const latest = pendingUpload()
    vi.mocked(uploadFile).mockReturnValueOnce(first.promise).mockReturnValueOnce(latest.promise)
    const wrapper = await openHostEditor({ ...existingHost, authType: 2 })
    await wrapper.get('input[type="checkbox"]').setValue(true)

    await selectKeyFile(wrapper, 'first.key')
    await selectKeyFile(wrapper, 'latest.key')

    const save = wrapper.get('[data-test="save-host"]')
    expect(save.attributes('disabled')).toBeDefined()
    await save.trigger('click')
    expect(updateHost).not.toHaveBeenCalled()

    latest.resolve('uploaded-latest.key')
    await flushPromises()
    expect(save.attributes('disabled')).toBeUndefined()

    first.resolve('uploaded-first.key')
    await flushPromises()
    expect(wrapper.get('.filename').text()).toBe('latest.key')
    await save.trigger('click')
    await flushPromises()

    expect(updateHost).toHaveBeenCalledWith(expect.objectContaining({ sshKeyFilename: 'uploaded-latest.key' }))
    wrapper.unmount()
  })

  it('does not put an upload from a closed editor into another host form', async () => {
    const upload = pendingUpload()
    vi.mocked(uploadFile).mockReturnValueOnce(upload.promise)
    const keyHost = { ...existingHost, authType: 2 }
    const wrapper = await openHostEditor(keyHost)
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await selectKeyFile(wrapper, 'closed-editor.key')
    await wrapper.get('[data-test="cancel-host"]').trigger('click')
    await wrapper.vm.handleOpen('EDIT', { ...keyHost, id: 2 })
    await wrapper.get('input[type="checkbox"]').setValue(true)

    upload.resolve('uploaded-closed-editor.key')
    await flushPromises()

    expect(wrapper.get('.filename').text()).toBe('')
    expect(wrapper.get('[data-test="save-host"]').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })
})
